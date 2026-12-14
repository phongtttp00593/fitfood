-- Chạy sau src/main/resources/db/loyalty.sql trên database thử nghiệm.
-- Không giữ lại giao dịch. Các cột IDENTITY vẫn tăng sau khi kiểm thử.
SET QUOTED_IDENTIFIER ON;
SET NOCOUNT ON;
SET XACT_ABORT ON;

BEGIN TRY
    BEGIN TRANSACTION;
    DECLARE @admin BIGINT = (
        SELECT MIN(id) FROM dbo.fitfood_users WHERE role = 'ADMIN'
    );
    DECLARE @member BIGINT = (
        SELECT MIN(id) FROM dbo.fitfood_users WHERE role = 'USER'
    );
    IF @member IS NULL OR @admin IS NULL
        THROW 51100, N'Cần một quản trị viên và một khách hàng.', 1;

    DECLARE @before BIGINT = (
        SELECT COALESCE(SUM(points), 0)
        FROM dbo.fitfood_point_events WHERE user_id = @member
    );

    INSERT dbo.fitfood_point_adjustments(user_id, admin_id, request_id, points, reason)
    VALUES (@member, @admin, NEWID(), 50, N'Kiểm thử điều chỉnh điểm');

    IF (SELECT SUM(points) FROM dbo.fitfood_point_events WHERE user_id = @member)
        <> @before + 50
        THROW 51101, N'Điều chỉnh không vào số dư.', 1;

    INSERT dbo.fitfood_reward_vouchers(user_id, request_id, title, cost, amount, minimum_amount)
    VALUES (@member, NEWID(), N'Bữa sáng', 9, 10000, 60000);
    DECLARE @ticket BIGINT = SCOPE_IDENTITY();

    IF (SELECT SUM(points) FROM dbo.fitfood_point_events WHERE user_id = @member)
        <> @before + 41
        THROW 51102, N'Đổi voucher không trừ đúng điểm.', 1;

    INSERT dbo.fitfood_orders(user_id, subtotal, discount, total)
    VALUES (@member, 80000, 10000, 70000);
    DECLARE @cancel BIGINT = SCOPE_IDENTITY();

    UPDATE dbo.fitfood_reward_vouchers SET order_id = @cancel
    WHERE id = @ticket;
    UPDATE dbo.fitfood_orders SET status = N'Đã hủy' WHERE id = @cancel;

    IF EXISTS (
        SELECT 1 FROM dbo.fitfood_reward_vouchers
        WHERE id = @ticket AND order_id IS NOT NULL
    )
        THROW 51103, N'Hủy đơn phải trả voucher về ví.', 1;

    IF (SELECT SUM(points) FROM dbo.fitfood_point_events WHERE user_id = @member)
        <> @before + 41
        THROW 51104, N'Không được hoàn cả voucher lẫn điểm.', 1;

    UPDATE dbo.fitfood_reward_vouchers SET returned_at = SYSDATETIME()
    WHERE id = @ticket AND order_id IS NULL AND returned_at IS NULL;

    IF (SELECT SUM(points) FROM dbo.fitfood_point_events WHERE user_id = @member)
        <> @before + 50
        THROW 51105, N'Không hoàn đúng số điểm sau khi trả voucher.', 1;

    INSERT dbo.fitfood_reward_vouchers(user_id, request_id, title, cost, amount, minimum_amount)
    VALUES (@member, NEWID(), N'Bữa trưa', 18, 20000, 120000);
    DECLARE @used BIGINT = SCOPE_IDENTITY();

    INSERT dbo.fitfood_orders(user_id, subtotal, discount, total)
    VALUES (@member, 155000, 25000, 130000);
    DECLARE @completed BIGINT = SCOPE_IDENTITY();

    UPDATE dbo.fitfood_reward_vouchers SET order_id = @completed
    WHERE id = @used;
    INSERT dbo.fitfood_points(user_id, order_id, kind, points)
    VALUES (@member, @completed, 'REDEEM', -5);

    UPDATE dbo.fitfood_orders SET status = N'Hoàn thành' WHERE id = @completed;
    DELETE dbo.fitfood_orders WHERE id = @completed;

    IF NOT EXISTS (
        SELECT 1 FROM dbo.fitfood_reward_vouchers
        WHERE id = @used AND order_id = @completed AND returned_at IS NULL
    )
        THROW 51106, N'Voucher đã dùng bị mở lại khi xóa lịch sử.', 1;

    IF (SELECT SUM(points) FROM dbo.fitfood_point_events WHERE user_id = @member)
        <> @before + 50 - 18 - 5 + 13
        THROW 51107, N'Sai số dư khi kết hợp voucher và đổi điểm.', 1;

    SELECT kind, points, created_at
    FROM dbo.fitfood_point_events
    WHERE user_id = @member AND (
        (kind IN ('VOUCHER','RETURN') AND id IN (@ticket, @used))
        OR order_id = @completed
    )
    ORDER BY created_at;

    ROLLBACK TRANSACTION;
    PRINT N'Kiểm thử voucher và điều chỉnh điểm thành công.';
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
