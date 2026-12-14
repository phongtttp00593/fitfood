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
CREATE OR ALTER TRIGGER dbo.fitfood_order_points
ON dbo.fitfood_orders AFTER UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;

    INSERT dbo.fitfood_points (user_id, order_id, kind, points)
    SELECT i.user_id, i.id, 'EARN', FLOOR((i.subtotal - i.discount) / 10000)
    FROM inserted i JOIN deleted d ON d.id = i.id
    WHERE i.status = N'Hoàn thành' AND d.status <> N'Hoàn thành'
      AND i.user_id IS NOT NULL AND i.subtotal - i.discount >= 10000
      AND NOT EXISTS (SELECT 1 FROM dbo.fitfood_points p
                      WHERE p.order_id = i.id AND p.kind IN ('EARN','REFUND'));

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
