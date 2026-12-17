USE [FITFOOD];
GO
SET NOCOUNT ON;
SET XACT_ABORT ON;
GO

/* 06. CAP 28 QUYEN CHINH XAC THEO BANG NGUOI DUNG */
BEGIN TRY
    BEGIN TRANSACTION;

    DECLARE @Roles TABLE (
        MaVaiTroCode VARCHAR(50) PRIMARY KEY,
        TenVaiTro NVARCHAR(100) NOT NULL
    );
    INSERT INTO @Roles VALUES
        ('KHACH_HANG', N'Khách hàng'),
        ('QUAN_TRI', N'Quản trị viên'),
        ('NHAN_VIEN', N'Nhân viên'),
        ('KHACH_VANG_LAI', N'Khách vãng lai');

    INSERT INTO dbo.VaiTro (MaVaiTroCode, TenVaiTro)
    SELECT r.MaVaiTroCode, r.TenVaiTro FROM @Roles r
    WHERE NOT EXISTS (SELECT 1 FROM dbo.VaiTro v WHERE v.MaVaiTroCode = r.MaVaiTroCode);

    UPDATE v SET TenVaiTro = r.TenVaiTro
    FROM dbo.VaiTro v JOIN @Roles r ON r.MaVaiTroCode = v.MaVaiTroCode;

    DECLARE @Matrix TABLE (
        STT INT PRIMARY KEY,
        MaQuyenCode VARCHAR(100) NOT NULL UNIQUE,
        TenQuyen NVARCHAR(255) NOT NULL,
        KhachHang BIT NOT NULL,
        [Admin] BIT NOT NULL,
        NhanVien BIT NOT NULL,
        KhachVangLai BIT NOT NULL
    );

    INSERT INTO @Matrix VALUES
    ( 1, 'DANG_NHAP',                N'Đăng nhập',                       1,1,1,1),
    ( 2, 'DANG_KY',                  N'Đăng ký tài khoản',               1,0,0,1),
    ( 3, 'QUEN_MAT_KHAU',            N'Quên mật khẩu',                   1,1,1,0),
    ( 4, 'XEM_THUC_DON',             N'Xem thực đơn',                    1,1,1,1),
    ( 5, 'XEM_DANH_MUC',             N'Xem danh mục / loại sản phẩm',    1,1,1,1),
    ( 6, 'XEM_CHI_TIET_SAN_PHAM',    N'Xem chi tiết sản phẩm',          1,1,1,1),
    ( 7, 'TIM_KIEM_SAN_PHAM',        N'Tìm kiếm sản phẩm',               1,1,1,1),
    ( 8, 'CHON_GOI_AN',              N'Chọn gói ăn',                     1,0,0,0),
    ( 9, 'THEM_GIO_HANG',            N'Thêm vào giỏ hàng',               1,0,0,0),
    (10, 'XEM_SUA_GIO_HANG',         N'Xem / chỉnh sửa giỏ hàng',        1,0,0,0),
    (11, 'DAT_HANG',                 N'Đặt hàng',                        1,0,0,0),
    (12, 'THANH_TOAN',               N'Thanh toán',                      1,0,0,0),
    (13, 'AP_DUNG_KHUYEN_MAI',      N'Nhập mã khuyến mãi',              1,0,0,0),
    (14, 'CHON_DOI_MON',             N'Chọn / đổi món ăn',               1,0,0,0),
    (15, 'XEM_LICH_SU_DON_HANG',     N'Xem lịch sử đơn hàng',            1,1,1,0),
    (16, 'THEO_DOI_DON_HANG',        N'Theo dõi trạng thái đơn hàng',    1,1,1,0),
    (17, 'QUAN_LY_DON_HANG',         N'Quản lý đơn hàng',                0,1,0,0),
    (18, 'QUAN_LY_SAN_PHAM',         N'Quản lý sản phẩm',                0,1,0,0),
    (19, 'QUAN_LY_DANH_MUC',         N'Quản lý danh mục',                0,1,0,0),
    (20, 'QUAN_LY_KHUYEN_MAI',       N'Quản lý khuyến mãi',              0,1,0,0),
    (21, 'QUAN_LY_KHACH_HANG',       N'Quản lý khách hàng',              0,1,1,0),
    (22, 'QUAN_LY_GIAO_HANG',        N'Quản lý giao hàng',               0,1,1,0),
    (23, 'XEM_BAO_CAO',             N'Xem báo cáo / thống kê',          0,1,0,0),
    (24, 'HUY_DON_HANG',             N'Hủy Đặt Hàng',                    1,0,0,0),
    (25, 'SUA_THONG_TIN_KHACH_HANG', N'Chỉnh sửa thông tin khách hàng', 1,0,0,0),
    (26, 'XEM_THONG_TIN_KHACH_HANG', N'Xem thông tin khách hàng',        1,1,1,0),
    (27, 'HO_TRO_KHACH_HANG',        N'Chăm sóc khách hàng',             1,1,1,0),
    (28, 'HOA_DON',                  N'Hóa Đơn',                          1,1,1,0);

    IF (SELECT COUNT(*) FROM @Matrix) <> 28
        OR (SELECT COUNT(*) FROM @Matrix WHERE KhachHang = 1) <> 21
        OR (SELECT COUNT(*) FROM @Matrix WHERE [Admin] = 1) <> 18
        OR (SELECT COUNT(*) FROM @Matrix WHERE NhanVien = 1) <> 13
        OR (SELECT COUNT(*) FROM @Matrix WHERE KhachVangLai = 1) <> 6
    BEGIN
        THROW 51003, N'So quyen trong ma tran khong dung bang goc, khong cap nhat.', 1;
    END;

    INSERT INTO dbo.Quyen (MaQuyenCode, TenQuyen)
    SELECT m.MaQuyenCode, m.TenQuyen FROM @Matrix m
    WHERE NOT EXISTS (SELECT 1 FROM dbo.Quyen q WHERE q.MaQuyenCode = m.MaQuyenCode);

    UPDATE q SET TenQuyen = m.TenQuyen
    FROM dbo.Quyen q JOIN @Matrix m ON m.MaQuyenCode = q.MaQuyenCode;

    DECLARE @Expected TABLE (
        MaVaiTroCode VARCHAR(50) NOT NULL,
        MaQuyenCode VARCHAR(100) NOT NULL,
        PRIMARY KEY (MaVaiTroCode, MaQuyenCode)
    );

    INSERT INTO @Expected (MaVaiTroCode, MaQuyenCode)
    SELECT x.MaVaiTroCode, m.MaQuyenCode
    FROM @Matrix AS m
    CROSS APPLY (VALUES
        ('KHACH_HANG', m.KhachHang),
        ('QUAN_TRI', m.[Admin]),
        ('NHAN_VIEN', m.NhanVien),
        ('KHACH_VANG_LAI', m.KhachVangLai)
    ) AS x(MaVaiTroCode, DuocPhep)
    WHERE x.DuocPhep = 1;

    DELETE pq
    FROM dbo.PhanQuyen pq
    JOIN dbo.VaiTro vt ON vt.MaVaiTro = pq.MaVaiTro
    JOIN dbo.Quyen q ON q.MaQuyen = pq.MaQuyen
    JOIN @Roles r ON r.MaVaiTroCode = vt.MaVaiTroCode
    WHERE NOT EXISTS (
        SELECT 1 FROM @Expected e
        WHERE e.MaVaiTroCode = vt.MaVaiTroCode AND e.MaQuyenCode = q.MaQuyenCode
    );

    INSERT INTO dbo.PhanQuyen (MaVaiTro, MaQuyen)
    SELECT vt.MaVaiTro, q.MaQuyen
    FROM @Expected e
    JOIN dbo.VaiTro vt ON vt.MaVaiTroCode = e.MaVaiTroCode
    JOIN dbo.Quyen q ON q.MaQuyenCode = e.MaQuyenCode
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.PhanQuyen pq
        WHERE pq.MaVaiTro = vt.MaVaiTro AND pq.MaQuyen = q.MaQuyen
    );

    IF EXISTS (
        SELECT 1
        FROM (VALUES
            ('KHACH_HANG', 21), ('QUAN_TRI', 18),
            ('NHAN_VIEN', 13), ('KHACH_VANG_LAI', 6)
        ) AS expected(MaVaiTroCode, SoQuyen)
        OUTER APPLY (
            SELECT COUNT(*) AS SoThucTe
            FROM dbo.PhanQuyen pq
            JOIN dbo.VaiTro vt ON pq.MaVaiTro = vt.MaVaiTro
            WHERE vt.MaVaiTroCode = expected.MaVaiTroCode
        ) AS actual
        WHERE expected.SoQuyen <> actual.SoThucTe
    )
    BEGIN
        THROW 51004, N'Ket qua phan quyen khong dung 21/18/13/6. Da huy giao dich.', 1;
    END;

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
GO

IF NOT EXISTS (SELECT 1 FROM dbo.Quyen WHERE MaQuyenCode = 'XEM_TONG_QUAN')
    INSERT INTO dbo.Quyen (MaQuyenCode, TenQuyen)
    VALUES ('XEM_TONG_QUAN', N'Xem tổng quan Dashboard');
GO

