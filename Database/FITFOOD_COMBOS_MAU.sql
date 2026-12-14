-- Chạy toàn bộ file sau khi tạo bảng sản phẩm. Không sửa combo đã có.
USE FITFOOD;
SET NOCOUNT ON;
SET XACT_ABORT ON;
BEGIN TRANSACTION;

-- Đồng bộ với ComboService.schema() khi chưa khởi động ứng dụng.
IF OBJECT_ID(N'dbo.fitfood_combos', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_combos (
        id bigint IDENTITY PRIMARY KEY,
        title nvarchar(80) NOT NULL,
        percent_off int NOT NULL,
        starts_at datetime2 NOT NULL,
        ends_at datetime2 NOT NULL,
        quota int NOT NULL,
        sold int NOT NULL DEFAULT 0,
        enabled bit NOT NULL DEFAULT 1,
        cover_image varbinary(max) NULL,
        CHECK (sold BETWEEN 0 AND quota AND starts_at < ends_at AND percent_off BETWEEN 0 AND 100)
    );
END
ELSE IF COL_LENGTH(N'dbo.fitfood_combos', N'cover_image') IS NULL
    ALTER TABLE dbo.fitfood_combos ADD cover_image varbinary(max) NULL;

IF OBJECT_ID(N'dbo.fitfood_combo_items', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_combo_items (
        combo_id bigint REFERENCES dbo.fitfood_combos(id),
        product_id bigint REFERENCES dbo.fitfood_products(id),
        portions int NOT NULL CHECK (portions > 0),
        PRIMARY KEY (combo_id, product_id)
    );
END

DECLARE @start datetime2(0) = DATEADD(minute, DATEDIFF(minute, 0, DATEADD(hour, 7, SYSUTCDATETIME())), 0);
DECLARE @samples TABLE (title nvarchar(80), discount int, dish nvarchar(150), drink nvarchar(150));
INSERT @samples VALUES
    (N'Bữa trưa gà tiêu đen', 10, N'Cơm gà sốt tiêu đen', N'Nước ép cam'),
    (N'Salad tôm nhiệt đới', 15, N'Salad tôm', N'Sinh tố xoài'),
    (N'Cá hồi và dứa tươi', 12, N'Cơm cá hồi áp chảo', N'Nước ép dứa');

DECLARE @added TABLE (id bigint, title nvarchar(80));
INSERT dbo.fitfood_combos(title, percent_off, starts_at, ends_at, quota, enabled)
OUTPUT inserted.id, inserted.title INTO @added
SELECT s.title, s.discount, @start, DATEADD(day, 30, @start), 20, 1
FROM @samples s
WHERE NOT EXISTS (
    SELECT 1 FROM dbo.fitfood_combos c WITH (UPDLOCK, HOLDLOCK) WHERE c.title = s.title
);

INSERT dbo.fitfood_combo_items(combo_id, product_id, portions)
SELECT a.id, p.id, 1
FROM @added a
JOIN @samples s ON s.title = a.title
JOIN dbo.fitfood_products p ON p.name IN (s.dish, s.drink)
JOIN dbo.fitfood_categories c ON c.id = p.category_id
WHERE p.active = 1 AND c.active = 1 AND p.stock > 0;

IF EXISTS (
    SELECT 1 FROM @added a
    LEFT JOIN dbo.fitfood_combo_items i ON i.combo_id = a.id
    LEFT JOIN dbo.fitfood_products p ON p.id = i.product_id
    GROUP BY a.id HAVING COUNT(i.product_id) <> 2 OR COUNT(DISTINCT p.name) <> 2
)
    THROW 50001, N'Kiểm tra tên món, trạng thái và tồn kho trước khi tạo combo mẫu.', 1;

COMMIT;
SELECT id, title FROM @added;
