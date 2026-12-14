-- Chọn cơ sở dữ liệu thử nghiệm. Khi chạy trong SSMS, chạy toàn bộ file.
-- Dữ liệu thử được hoàn tác. Số thứ tự IDENTITY vẫn tăng.
SET QUOTED_IDENTIFIER ON;
SET NOCOUNT ON;
SET XACT_ABORT ON;
IF OBJECT_ID(N'dbo.fitfood_points', N'U') IS NULL
   OR NOT EXISTS (SELECT 1 FROM sys.triggers
                  WHERE object_id = OBJECT_ID(N'dbo.fitfood_order_points', N'TR')
                    AND parent_id = OBJECT_ID(N'dbo.fitfood_orders') AND is_disabled = 0)
    THROW 51005, N'Kiểm tra database đang chọn. Chạy src/main/resources/db/loyalty.sql trong database đó và bảo đảm trigger fitfood_order_points đang bật.', 1;

BEGIN TRY
    BEGIN TRANSACTION;
    DECLARE @user BIGINT = (SELECT MIN(id) FROM dbo.fitfood_users);
    IF @user IS NULL THROW 51000, N'Cần một tài khoản thử nghiệm.', 1;

    INSERT dbo.fitfood_orders(user_id, subtotal, discount, delivery_fee, total)
    VALUES (@user, 105000, 6000, 15000, 114000);
    DECLARE @first BIGINT = SCOPE_IDENTITY();

    UPDATE dbo.fitfood_orders SET status = N'Đang giao' WHERE id = @first;
    IF EXISTS (SELECT 1 FROM dbo.fitfood_points WHERE order_id = @first)
        THROW 51001, N'Cộng điểm quá sớm.', 1;

    UPDATE dbo.fitfood_orders SET status = N'Hoàn thành' WHERE id = @first;
    UPDATE dbo.fitfood_orders SET status = N'Hoàn thành' WHERE id = @first;
    DELETE dbo.fitfood_orders WHERE id = @first;
    IF (SELECT COUNT(*) FROM dbo.fitfood_points
        WHERE order_id = @first AND kind = 'EARN' AND points = 9) <> 1
        THROW 51002, N'Sai điểm thưởng hoặc mất lịch sử.', 1;

    INSERT dbo.fitfood_orders(user_id, subtotal, discount, total)
    VALUES (@user, 50000, 5000, 45000);
    DECLARE @second BIGINT = SCOPE_IDENTITY();
    INSERT dbo.fitfood_points(user_id, order_id, kind, points)
    VALUES (@user, @second, 'REDEEM', -5);

    UPDATE dbo.fitfood_orders SET status = N'Đã hủy' WHERE id = @second;
    IF NOT EXISTS (SELECT 1 FROM dbo.fitfood_points
                   WHERE order_id = @second AND kind = 'REFUND' AND points = 5)
        THROW 51003, N'Chưa hoàn điểm khi hủy.', 1;

    DELETE dbo.fitfood_orders WHERE id = @second;
    IF (SELECT COUNT(*) FROM dbo.fitfood_points WHERE order_id = @second) <> 2
        THROW 51004, N'Sai số giao dịch sau khi xóa đơn đã hủy.', 1;

    SELECT order_id, kind, points, created_at
    FROM dbo.fitfood_points
    WHERE order_id IN (@first, @second)
    ORDER BY id;

    ROLLBACK TRANSACTION;
    PRINT N'Kiểm thử điểm thành viên thành công.';
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
