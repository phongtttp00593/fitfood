/* Chạy một lần trong SQL Server Management Studio trên database FITFOOD. */
USE FITFOOD;
GO
SET XACT_ABORT ON;
GO
IF OBJECT_ID(N'dbo.CK_fitfood_user_role', N'C') IS NOT NULL
    ALTER TABLE dbo.fitfood_users DROP CONSTRAINT CK_fitfood_user_role;
GO
IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = N'CK_fitfood_user_role')
    ALTER TABLE dbo.fitfood_users ADD CONSTRAINT CK_fitfood_user_role
        CHECK ([role] IN ('USER', 'EMPLOYEE', 'ADMIN'));
GO
IF OBJECT_ID(N'dbo.fitfood_employee_permissions', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_employee_permissions (
        user_id BIGINT NOT NULL,
        permission_id INT NOT NULL,
        CONSTRAINT PK_fitfood_employee_permissions PRIMARY KEY (user_id, permission_id),
        CONSTRAINT FK_ff_employee_permission_user FOREIGN KEY (user_id) REFERENCES dbo.fitfood_users(id) ON DELETE CASCADE,
        CONSTRAINT FK_ff_employee_permission_right FOREIGN KEY (permission_id) REFERENCES dbo.Quyen(MaQuyen)
    );
END;
GO
IF NOT EXISTS (SELECT 1 FROM dbo.Quyen WHERE MaQuyenCode = 'XEM_TONG_QUAN')
    INSERT INTO dbo.Quyen (MaQuyenCode, TenQuyen)
    VALUES ('XEM_TONG_QUAN', N'Xem tổng quan Dashboard');
GO
