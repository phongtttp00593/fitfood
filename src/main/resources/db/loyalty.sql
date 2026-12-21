SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO
IF OBJECT_ID(N'dbo.fitfood_points', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_points (
        id BIGINT IDENTITY PRIMARY KEY,
        user_id BIGINT NOT NULL REFERENCES dbo.fitfood_users(id),
        -- Keep the order number even after order history is deleted.
        order_id BIGINT NOT NULL,
        kind VARCHAR(8) NOT NULL,
        points BIGINT NOT NULL,
        created_at DATETIME2 NOT NULL DEFAULT SYSDATETIME(),
        UNIQUE (order_id, kind),
        CHECK ((kind IN ('EARN','REFUND') AND points > 0)
            OR (kind = 'REDEEM' AND points < 0))
    );
    CREATE INDEX IX_points_history ON dbo.fitfood_points(user_id, id DESC)
        INCLUDE (points, kind, order_id, created_at);
END
GO
IF OBJECT_ID(N'dbo.fitfood_point_adjustments', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_point_adjustments (
        id BIGINT IDENTITY PRIMARY KEY,
        user_id BIGINT NOT NULL REFERENCES dbo.fitfood_users(id),
        admin_id BIGINT NOT NULL REFERENCES dbo.fitfood_users(id),
        request_id UNIQUEIDENTIFIER NOT NULL UNIQUE,
        points BIGINT NOT NULL,
        reason NVARCHAR(250) NOT NULL,
        created_at DATETIME2 NOT NULL DEFAULT SYSDATETIME(),
        CHECK (points BETWEEN -10000 AND 10000 AND points <> 0),
        CHECK (user_id <> admin_id),
        CHECK (LEN(reason) BETWEEN 5 AND 250)
    );
    CREATE INDEX IX_point_adjustment_user
        ON dbo.fitfood_point_adjustments(user_id, id DESC)
        INCLUDE (points, created_at);
END
GO
IF OBJECT_ID(N'dbo.fitfood_reward_vouchers', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_reward_vouchers (
        id BIGINT IDENTITY PRIMARY KEY,
        user_id BIGINT NOT NULL REFERENCES dbo.fitfood_users(id),
        request_id UNIQUEIDENTIFIER NOT NULL,
        title NVARCHAR(100) NOT NULL,
        cost BIGINT NOT NULL CHECK (cost > 0),
        amount BIGINT NOT NULL CHECK (amount > 0),
        minimum_amount BIGINT NOT NULL,
        issued_at DATETIME2 NOT NULL DEFAULT SYSDATETIME(),
        returned_at DATETIME2 NULL,
        order_id BIGINT NULL,
        UNIQUE (user_id, request_id),
        CHECK (minimum_amount >= amount),
        CHECK (returned_at IS NULL OR order_id IS NULL)
    );

    CREATE UNIQUE INDEX UX_reward_voucher_order
        ON dbo.fitfood_reward_vouchers(order_id)
        WHERE order_id IS NOT NULL;

    CREATE INDEX IX_reward_wallet
        ON dbo.fitfood_reward_vouchers(user_id, id DESC)
        INCLUDE (issued_at, returned_at, order_id, cost);
END
GO
-- Gộp các giao dịch để tính số dư và hiển thị lịch sử điểm.
CREATE OR ALTER VIEW dbo.fitfood_point_events AS
    SELECT id, user_id, order_id, kind, points, created_at
    FROM dbo.fitfood_points
    UNION ALL
    SELECT id, user_id, NULL, 'ADJUST', points, created_at
    FROM dbo.fitfood_point_adjustments
    UNION ALL
    -- Đổi voucher làm giảm số dư theo số điểm đã bỏ ra.
    SELECT id, user_id, NULL, 'VOUCHER', -cost, issued_at
    FROM dbo.fitfood_reward_vouchers
    UNION ALL
    -- Trả voucher cộng lại đúng số điểm đã đổi.
    SELECT id, user_id, NULL, 'RETURN', cost, returned_at
    FROM dbo.fitfood_reward_vouchers
    WHERE returned_at IS NOT NULL;
GO
-- Tự xử lý điểm và voucher khi đơn hàng được cập nhật hoặc xóa.
CREATE OR ALTER TRIGGER dbo.fitfood_order_points
ON dbo.fitfood_orders AFTER UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;

    -- A cancelled purchase releases its ticket. Keep completed purchases
    -- linked even after the customer removes the order from history.
    UPDATE v SET order_id = NULL
    FROM dbo.fitfood_reward_vouchers v
    JOIN deleted d ON d.id = v.order_id
    LEFT JOIN inserted i ON i.id = d.id
    WHERE d.status <> N'Hoàn thành'
      AND (i.id IS NULL OR i.status = N'Đã hủy');

    -- Khi đơn chuyển sang Hoàn thành, mỗi 10.000 đồng tiền hàng sau giảm được 1 điểm.
    INSERT dbo.fitfood_points (user_id, order_id, kind, points)
    SELECT i.user_id, i.id, 'EARN', FLOOR((i.subtotal - i.discount) / 10000)
    FROM inserted i JOIN deleted d ON d.id = i.id
    WHERE i.status = N'Hoàn thành' AND d.status <> N'Hoàn thành'
      AND i.user_id IS NOT NULL AND i.subtotal - i.discount >= 10000
      AND NOT EXISTS (SELECT 1 FROM dbo.fitfood_points p
                      WHERE p.order_id = i.id AND p.kind IN ('EARN','REFUND'));

    -- Khi hủy hoặc xóa đơn chưa hoàn thành, hoàn lại điểm đã dùng và tránh hoàn trùng.
    INSERT dbo.fitfood_points (user_id, order_id, kind, points)
    SELECT r.user_id, d.id, 'REFUND', -r.points
    FROM deleted d
    LEFT JOIN inserted i ON i.id = d.id
    JOIN dbo.fitfood_points r ON r.order_id = d.id AND r.kind = 'REDEEM'
    WHERE d.status <> N'Hoàn thành'
      AND (i.id IS NULL OR i.status = N'Đã hủy')
      AND NOT EXISTS (SELECT 1 FROM dbo.fitfood_points p
                      WHERE p.order_id = d.id AND p.kind IN ('REFUND','EARN'));
END
