USE [FITFOOD];
GO
SET NOCOUNT ON;
SET XACT_ABORT ON;
GO

/* 07. DU LIEU MAU */
BEGIN TRY
    BEGIN TRANSACTION;

    INSERT INTO dbo.fitfood_categories ([name], [description], active)
    VALUES
       (N'Cơm dinh dưỡng', N'Các món cơm cân bằng dinh dưỡng', 1),
       (N'Salad', N'Salad rau củ và thịt', 1),
       (N'Đồ uống', N'Sinh tố và nước ép tươi', 1),
       (N'Gói ăn', N'Gói ăn theo ngày', 1);

    INSERT INTO dbo.fitfood_products (category_id, [name], [description], price, stock, image_url, active)
    SELECT c.id, s.product_name, s.detail, s.price, 50, s.image_url, 1
    FROM (VALUES
       (N'Cơm dinh dưỡng', N'Cơm gà sốt tiêu đen', N'Cơm gạo lứt cùng ức gà và sốt tiêu đen', 65000.00, N'/images/chicken-bowl.jpg'),
       (N'Cơm dinh dưỡng', N'Cơm bò xào rau củ', N'Cơm gạo lứt, thịt bò và rau củ', 75000.00, N'/images/beef-bowl.jpg'),
       (N'Cơm dinh dưỡng', N'Cơm cá hồi áp chảo', N'Cá hồi ăn kèm cơm và rau xanh', 95000.00, N'/images/salmon-bowl.jpg'),
       (N'Salad', N'Salad ức gà', N'Rau xanh, cà chua, dưa chuột và ức gà', 60000.00, N'/images/chicken-salad.jpg'),
       (N'Salad', N'Salad cá ngừ', N'Cá ngừ với rau xanh và sốt', 65000.00, N'/images/green-bowl.jpg'),
       (N'Salad', N'Salad tôm', N'Tôm tươi với rau củ', 70000.00, N'/images/seafood-bowl.jpg'),
       (N'Đồ uống', N'Sinh tố bơ', N'Sinh tố bơ nguyên chất', 40000.00, N'/images/avocado-smoothie.jpg'),
       (N'Đồ uống', N'Sinh tố xoài', N'Sinh tố xoài tươi', 40000.00, N'/images/mango-smoothie.jpg'),
       (N'Đồ uống', N'Nước ép cam', N'Nước ép cam tươi', 35000.00, N'/images/orange-juice.jpg'),
       (N'Đồ uống', N'Nước ép dứa', N'Nước ép dứa tươi', 35000.00, N'/images/pineapple-juice.jpg')
    ) AS s(category_name, product_name, detail, price, image_url)
    JOIN dbo.fitfood_categories AS c ON c.[name] = s.category_name;

    INSERT INTO dbo.fitfood_inventory (product_id, stock_quantity, reserved_quantity, reorder_level)
    SELECT id, 50, 0, 10 FROM dbo.fitfood_products;

    INSERT INTO dbo.fitfood_meal_plans ([name], [description], price, number_of_days, active)
    VALUES (N'Gói ăn 7 ngày', N'Chế độ dinh dưỡng 7 ngày', 450000, 7, 1),
           (N'Gói ăn 14 ngày', N'Chế độ dinh dưỡng 14 ngày', 850000, 14, 1),
           (N'Gói ăn 30 ngày', N'Chế độ dinh dưỡng 30 ngày', 1500000, 30, 1);

    INSERT INTO dbo.fitfood_meal_plan_items(meal_plan_id, product_id, quantity)
    SELECT m.id, p.id, 1
    FROM (VALUES
       (N'Gói ăn 7 ngày', N'Cơm gà sốt tiêu đen'),
       (N'Gói ăn 7 ngày', N'Salad ức gà'),
       (N'Gói ăn 14 ngày', N'Cơm bò xào rau củ'),
       (N'Gói ăn 14 ngày', N'Salad cá ngừ'),
       (N'Gói ăn 30 ngày', N'Cơm cá hồi áp chảo'),
       (N'Gói ăn 30 ngày', N'Salad tôm')
    ) AS s(plan_name, product_name)
    JOIN dbo.fitfood_meal_plans m ON m.[name] = s.plan_name
    JOIN dbo.fitfood_products p ON p.[name] = s.product_name;

    INSERT INTO dbo.fitfood_promotions
       (code, [name], promotion_type, percent_discount, amount_discount, starts_at, ends_at,
        minimum_order, maximum_discount, active)
    VALUES
       ('FITFOOD10', N'Giảm 10%', 'FOOD', 10, NULL, SYSDATETIME(), DATEADD(DAY,30,SYSDATETIME()), 100000, 100000, 1),
       ('CHAOMUNG50', N'Giảm 50.000đ', 'FOOD', NULL, 50000, SYSDATETIME(), DATEADD(DAY,30,SYSDATETIME()), 200000, 50000, 1),
       ('DINHDUONG20', N'Giảm 20%', 'FOOD', 20, NULL, SYSDATETIME(), DATEADD(DAY,30,SYSDATETIME()), 300000, 200000, 1),
       ('FREESHIP', N'Miễn phí vận chuyển', 'FREE_SHIPPING', NULL, NULL, SYSDATETIME(), DATEADD(DAY,30,SYSDATETIME()), 0, NULL, 1);

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
GO

/* 08. BAO CAO/VIEW CO SAN */
CREATE VIEW dbo.v_fitfood_order_summary
AS
SELECT o.id AS order_id, o.user_id, u.email, o.placed_at, o.[status],
       o.subtotal, o.discount, o.delivery_fee, o.total
FROM dbo.fitfood_orders AS o
JOIN dbo.fitfood_users AS u ON u.id = o.user_id;
GO

