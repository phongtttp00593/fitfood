USE [FITFOOD];
GO
SET NOCOUNT ON;
SET XACT_ABORT ON;
GO

/* 09. TAO DU LIEU MAU CHO BIEN THE MON AN (FOOD VARIANTS) CHO TAT CA MON */
-- Nhom Com dinh duong & Mon chinh (id: 1, 2, 3, 12, 14)
INSERT INTO dbo.food_variant_groups (food_id, group_name, is_required, allow_multiple, max_select, sort_order)
SELECT p.id, v.group_name, v.is_required, v.allow_multiple, v.max_select, v.sort_order
FROM dbo.fitfood_products p
CROSS JOIN (VALUES
    (N'1. Chọn Khẩu Phần (Size)', 1, 0, 1, 1),
    (N'2. Chọn Nền Tinh Bột (Carb)', 1, 0, 1, 2),
    (N'3. Topping & Sốt thêm', 0, 1, 2, 3)
) v(group_name, is_required, allow_multiple, max_select, sort_order)
WHERE p.id IN (1, 2, 3, 12, 14);

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Size S - Giảm cân (Low Carb)', -10000, -90, 0),
    (N'Size M - Tiêu chuẩn (Balance)', 0, 0, 1),
    (N'Size L - Tăng cơ (+50% đạm chính)', 25000, 165, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (1, 2, 3, 12, 14) AND g.sort_order = 1;

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Gạo lứt huyết rồng', 0, 110, 1),
    (N'Khoai lang mật nướng', 5000, 95, 0),
    (N'100% Rau xanh (Không tinh bột)', 0, 25, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (1, 2, 3, 12, 14) AND g.sort_order = 2;

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Trứng lòng đào ngâm tương', 12000, 75, 0),
    (N'Thêm Bơ sáp tươi (50g)', 18000, 80, 0),
    (N'Sốt mè rang Kewpie', 8000, 60, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (1, 2, 3, 12, 14) AND g.sort_order = 3;

-- Nhom Salad (id: 4, 5, 6, 11)
INSERT INTO dbo.food_variant_groups (food_id, group_name, is_required, allow_multiple, max_select, sort_order)
SELECT p.id, v.group_name, v.is_required, v.allow_multiple, v.max_select, v.sort_order
FROM dbo.fitfood_products p
CROSS JOIN (VALUES
    (N'1. Chọn Khẩu Phần (Size)', 1, 0, 1, 1),
    (N'2. Chọn Sốt Trộn Salad', 1, 0, 1, 2),
    (N'3. Topping Dinh Dưỡng', 0, 1, 3, 3)
) v(group_name, is_required, allow_multiple, max_select, sort_order)
WHERE p.id IN (4, 5, 6, 11);

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Size M - Tiêu chuẩn (300g)', 0, 0, 1),
    (N'Size L - Đầy đặn (+50% đạm & rau)', 22000, 140, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (4, 5, 6, 11) AND g.sort_order = 1;

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Sốt mè rang Kewpie', 0, 55, 1),
    (N'Sốt dầu giấm Balsamic (Ít calo)', 0, 20, 0),
    (N'Sốt chanh dây mật ong', 5000, 35, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (4, 5, 6, 11) AND g.sort_order = 2;

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Hạt quinoa & óc chó', 15000, 90, 0),
    (N'Trứng lòng đào ngâm tương', 12000, 75, 0),
    (N'Bơ sáp tươi (50g)', 18000, 80, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (4, 5, 6, 11) AND g.sort_order = 3;

-- Nhom Do uong (id: 7, 8, 9, 10, 13)
INSERT INTO dbo.food_variant_groups (food_id, group_name, is_required, allow_multiple, max_select, sort_order)
SELECT p.id, v.group_name, v.is_required, v.allow_multiple, v.max_select, v.sort_order
FROM dbo.fitfood_products p
CROSS JOIN (VALUES
    (N'1. Chọn Kích Cỡ (Size)', 1, 0, 1, 1),
    (N'2. Mức Đường / Độ Ngọt', 1, 0, 1, 2),
    (N'3. Mức Đá & Topping', 0, 1, 2, 3)
) v(group_name, is_required, allow_multiple, max_select, sort_order)
WHERE p.id IN (7, 8, 9, 10, 13);

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Size M (350ml)', 0, 0, 1),
    (N'Size L (500ml)', 10000, 65, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (7, 8, 9, 10, 13) AND g.sort_order = 1;

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Không đường (Nguyên chất)', 0, 0, 1),
    (N'Ít ngọt (Mật ong nguyên chất)', 5000, 25, 0),
    (N'Ngọt vừa (Đường ăn kiêng)', 0, 5, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (7, 8, 9, 10, 13) AND g.sort_order = 2;

INSERT INTO dbo.food_variant_options (group_id, option_name, extra_price, extra_calories, is_default, is_available)
SELECT g.id, o.option_name, o.extra_price, o.extra_calories, o.is_default, 1
FROM dbo.food_variant_groups g
CROSS JOIN (VALUES
    (N'Ít đá / Không đá', 0, 0, 0),
    (N'Hạt chia hữu cơ', 8000, 30, 0),
    (N'Yến mạch cán dẹt', 10000, 50, 0)
) o(option_name, extra_price, extra_calories, is_default)
WHERE g.food_id IN (7, 8, 9, 10, 13) AND g.sort_order = 3;
GO

