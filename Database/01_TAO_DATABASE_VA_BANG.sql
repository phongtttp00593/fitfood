/*
    BAN TONG HOP: FITFOOD DATABASE + CHAT USER/ADMIN (EDIT/RECALL) + FOOD VARIANTS
    DA TICH HOP: ROLE EMPLOYEE + EMPLOYEE PERMISSIONS + XEM_TONG_QUAN DASHBOARD.
    CANH BAO: FILE NAY GIU NGUYEN LENH DROP DATABASE FITFOOD TRONG SCRIPT GOC.
    CHI CHAY KHI MUON TAO LAI DATABASE TU DAU VA DA SAO LUU DU LIEU!
*/

USE master;
GO
SET NOCOUNT ON;
GO
IF DB_ID(N'FITFOOD') IS NOT NULL
BEGIN
    ALTER DATABASE [FITFOOD] SET SINGLE_USER WITH ROLLBACK IMMEDIATE;
    DROP DATABASE [FITFOOD];
END;
GO
CREATE DATABASE [FITFOOD];
GO
ALTER DATABASE [FITFOOD] SET MULTI_USER;
GO
USE [FITFOOD];
GO
SET NOCOUNT ON;
SET XACT_ABORT ON;
GO

/* 01. BANG SPRING BOOT/JPA DANG DUNG: KHONG TAO NguoiDung PHU */
CREATE TABLE dbo.fitfood_users (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_fitfood_users PRIMARY KEY,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    full_name NVARCHAR(120) NOT NULL,
    [role] VARCHAR(12) NOT NULL CONSTRAINT DF_fitfood_user_role DEFAULT ('USER'),
    enabled BIT NOT NULL CONSTRAINT DF_fitfood_user_enabled DEFAULT (1),
    created_at DATETIMEOFFSET(6) NOT NULL CONSTRAINT DF_fitfood_user_created DEFAULT (SYSDATETIMEOFFSET()),
    CONSTRAINT UQ_fitfood_user_email UNIQUE (email),
    CONSTRAINT CK_fitfood_user_role CHECK ([role] IN ('USER', 'EMPLOYEE', 'ADMIN'))
);
GO
CREATE TABLE dbo.fitfood_password_reset_tokens (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_ff_reset PRIMARY KEY,
    token_hash VARCHAR(64) NOT NULL CONSTRAINT UQ_ff_reset_token UNIQUE,
    user_id BIGINT NOT NULL,
    created_at DATETIMEOFFSET(6) NOT NULL,
    expires_at DATETIMEOFFSET(6) NOT NULL,
    used_at DATETIMEOFFSET(6) NULL,
    CONSTRAINT FK_ff_reset_user FOREIGN KEY (user_id) REFERENCES dbo.fitfood_users(id)
);
GO
CREATE INDEX IX_ff_reset_user_created ON dbo.fitfood_password_reset_tokens(user_id, created_at DESC);
GO

/* 02. DANH MUC - DUY NHAT MOT BANG DE WEBSITE VA SQL CUNG XEM */
CREATE TABLE dbo.fitfood_categories (
    id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_fitfood_categories PRIMARY KEY,
    [name] NVARCHAR(120) NOT NULL,
    [description] NVARCHAR(500) NULL,
    active BIT NOT NULL CONSTRAINT DF_ff_category_active DEFAULT (1),
    created_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_category_created DEFAULT (SYSDATETIME()),
    CONSTRAINT uk_fitfood_categories_name UNIQUE ([name])
);
GO

/* 03. BANG VAI TRO / QUYEN / PHAN QUYEN */
CREATE TABLE dbo.VaiTro (
    MaVaiTro INT IDENTITY(1,1) NOT NULL PRIMARY KEY,
    MaVaiTroCode VARCHAR(50) NOT NULL UNIQUE,
    TenVaiTro NVARCHAR(100) NOT NULL
);
GO
CREATE TABLE dbo.Quyen (
    MaQuyen INT IDENTITY(1,1) NOT NULL PRIMARY KEY,
    MaQuyenCode VARCHAR(100) NOT NULL UNIQUE,
    TenQuyen NVARCHAR(255) NOT NULL
);
GO
CREATE TABLE dbo.PhanQuyen (
    MaVaiTro INT NOT NULL,
    MaQuyen INT NOT NULL,
    CONSTRAINT PK_PhanQuyen PRIMARY KEY (MaVaiTro, MaQuyen),
    CONSTRAINT FK_FF_PQ_Role FOREIGN KEY (MaVaiTro) REFERENCES dbo.VaiTro(MaVaiTro),
    CONSTRAINT FK_FF_PQ_Perm FOREIGN KEY (MaQuyen) REFERENCES dbo.Quyen(MaQuyen)
);
GO
CREATE TABLE dbo.fitfood_employee_permissions (
    user_id BIGINT NOT NULL,
    permission_id INT NOT NULL,
    CONSTRAINT PK_fitfood_employee_permissions PRIMARY KEY (user_id, permission_id),
    CONSTRAINT FK_ff_employee_permission_user FOREIGN KEY (user_id)
        REFERENCES dbo.fitfood_users(id) ON DELETE CASCADE,
    CONSTRAINT FK_ff_employee_permission_right FOREIGN KEY (permission_id)
        REFERENCES dbo.Quyen(MaQuyen)
);
GO

/* 04. BANG NGHIEP VU: LIEN KET CHUNG 1 USER VA 1 DANH MUC */
IF OBJECT_ID(N'dbo.fitfood_customer_profiles', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_customer_profiles (
        user_id BIGINT NOT NULL PRIMARY KEY,
        phone VARCHAR(20) NULL,
        address NVARCHAR(255) NULL,
        birthday DATE NULL,
        gender NVARCHAR(20) NULL,
        CONSTRAINT FK_ff_profile_user FOREIGN KEY (user_id)
            REFERENCES dbo.fitfood_users(id)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_products', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_products (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        category_id BIGINT NOT NULL,
        name NVARCHAR(150) NOT NULL,
        description NVARCHAR(500) NULL,
        price DECIMAL(18,2) NOT NULL,
        stock INT NOT NULL CONSTRAINT DF_ff_product_stock DEFAULT (0),
        image_url NVARCHAR(500) NULL,
        active BIT NOT NULL CONSTRAINT DF_ff_product_active DEFAULT (1),
        created_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_product_created DEFAULT (SYSDATETIME()),
        CONSTRAINT CK_ff_product_price CHECK (price >= 0),
        CONSTRAINT CK_ff_product_stock CHECK (stock >= 0),
        CONSTRAINT FK_ff_product_category FOREIGN KEY (category_id)
            REFERENCES dbo.fitfood_categories(id)
    );
    CREATE INDEX IX_ff_product_category ON dbo.fitfood_products(category_id);
END;
GO
IF OBJECT_ID(N'dbo.fitfood_meal_plans', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_meal_plans (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        name NVARCHAR(150) NOT NULL,
        description NVARCHAR(500) NULL,
        price DECIMAL(18,2) NOT NULL,
        number_of_days INT NULL,
        active BIT NOT NULL CONSTRAINT DF_ff_plan_active DEFAULT (1),
        available_from DATE NULL,
        CONSTRAINT CK_ff_plan_price CHECK (price >= 0),
        CONSTRAINT CK_ff_plan_days CHECK (number_of_days IS NULL OR number_of_days > 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_meal_plan_items', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_meal_plan_items (
        meal_plan_id BIGINT NOT NULL,
        product_id BIGINT NOT NULL,
        quantity INT NOT NULL CONSTRAINT DF_ff_planitem_qty DEFAULT (1),
        CONSTRAINT PK_ff_planitem PRIMARY KEY (meal_plan_id, product_id),
        CONSTRAINT FK_ff_planitem_plan FOREIGN KEY (meal_plan_id) REFERENCES dbo.fitfood_meal_plans(id),
        CONSTRAINT FK_ff_planitem_product FOREIGN KEY (product_id) REFERENCES dbo.fitfood_products(id),
        CONSTRAINT CK_ff_planitem_qty CHECK (quantity > 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_carts', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_carts (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        user_id BIGINT NOT NULL UNIQUE,
        created_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_cart_created DEFAULT (SYSDATETIME()),
        CONSTRAINT FK_ff_cart_user FOREIGN KEY (user_id) REFERENCES dbo.fitfood_users(id)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_cart_items', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_cart_items (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        cart_id BIGINT NOT NULL,
        product_id BIGINT NOT NULL,
        quantity INT NOT NULL CONSTRAINT DF_ff_cartitem_qty DEFAULT (1),
        unit_price DECIMAL(18,2) NOT NULL,
        food_note NVARCHAR(500) NULL,
        meal_plan_name NVARCHAR(180) NULL,
        variant_name NVARCHAR(200) NULL,
        variant_options VARCHAR(500) NULL,
        extra_calories BIGINT NULL,
        CONSTRAINT UQ_ff_cartitem_product UNIQUE (cart_id, product_id),
        CONSTRAINT FK_ff_cartitem_cart FOREIGN KEY (cart_id) REFERENCES dbo.fitfood_carts(id),
        CONSTRAINT FK_ff_cartitem_product FOREIGN KEY (product_id) REFERENCES dbo.fitfood_products(id),
        CONSTRAINT CK_ff_cartitem_qty CHECK (quantity > 0),
        CONSTRAINT CK_ff_cartitem_price CHECK (unit_price >= 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_promotions', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_promotions (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        code VARCHAR(50) NOT NULL UNIQUE,
        name NVARCHAR(150) NOT NULL,
        promotion_type VARCHAR(20) NULL,
        percent_discount DECIMAL(5,2) NULL,
        amount_discount DECIMAL(18,2) NULL,
        starts_at DATETIME2(6) NOT NULL,
        ends_at DATETIME2(6) NOT NULL,
        minimum_order DECIMAL(18,2) NOT NULL CONSTRAINT DF_ff_promo_min DEFAULT (0),
        maximum_discount DECIMAL(18,2) NULL,
        active BIT NOT NULL CONSTRAINT DF_ff_promo_active DEFAULT (1),
        CONSTRAINT CK_ff_promo_dates CHECK (ends_at > starts_at),
        CONSTRAINT CK_ff_promo_percent CHECK (percent_discount IS NULL OR percent_discount BETWEEN 0 AND 100),
        CONSTRAINT CK_ff_promo_amount CHECK (amount_discount IS NULL OR amount_discount >= 0),
        CONSTRAINT CK_ff_promo_min CHECK (minimum_order >= 0),
        CONSTRAINT CK_ff_promo_max CHECK (maximum_discount IS NULL OR maximum_discount >= 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_orders', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_orders (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        user_id BIGINT NOT NULL,
        assigned_staff_id BIGINT NULL,
        promotion_id BIGINT NULL,
        placed_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_order_date DEFAULT (SYSDATETIME()),
        subtotal DECIMAL(18,2) NOT NULL CONSTRAINT DF_ff_order_subtotal DEFAULT (0),
        discount DECIMAL(18,2) NOT NULL CONSTRAINT DF_ff_order_discount DEFAULT (0),
        delivery_fee DECIMAL(18,2) NOT NULL CONSTRAINT DF_ff_order_shipping DEFAULT (0),
        total DECIMAL(18,2) NOT NULL CONSTRAINT DF_ff_order_total DEFAULT (0),
        status NVARCHAR(50) NOT NULL CONSTRAINT DF_ff_order_status DEFAULT (N'Chờ xác nhận'),
        note NVARCHAR(500) NULL,
        staff_assigned_at DATETIME2(6) NULL,
        staff_assignment_read_at DATETIME2(6) NULL,
        admin_notification_read_at DATETIME2(6) NULL,
        CONSTRAINT FK_ff_order_user FOREIGN KEY (user_id) REFERENCES dbo.fitfood_users(id),
        CONSTRAINT FK_ff_order_staff FOREIGN KEY (assigned_staff_id) REFERENCES dbo.fitfood_users(id),
        CONSTRAINT FK_ff_order_promotion FOREIGN KEY (promotion_id) REFERENCES dbo.fitfood_promotions(id),
        CONSTRAINT CK_ff_order_amount CHECK (subtotal >= 0 AND discount >= 0 AND delivery_fee >= 0 AND total >= 0)
    );
    CREATE INDEX IX_ff_order_user_date ON dbo.fitfood_orders(user_id, placed_at DESC);
    CREATE INDEX IX_ff_order_assigned_staff ON dbo.fitfood_orders(assigned_staff_id, placed_at DESC);
END;
GO
IF OBJECT_ID(N'dbo.fitfood_order_items', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_order_items (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        order_id BIGINT NOT NULL,
        product_id BIGINT NOT NULL,
        product_name NVARCHAR(150) NOT NULL,
        quantity INT NOT NULL,
        unit_price DECIMAL(18,2) NOT NULL,
        line_total DECIMAL(18,2) NOT NULL,
        variants_json NVARCHAR(MAX) NULL,
        variant_options VARCHAR(500) NULL,
        unit_final_price DECIMAL(18,2) NOT NULL CONSTRAINT DF_ff_orderitem_finalprice DEFAULT (0),
        CONSTRAINT FK_ff_orderitem_order FOREIGN KEY (order_id) REFERENCES dbo.fitfood_orders(id),
        CONSTRAINT FK_ff_orderitem_product FOREIGN KEY (product_id) REFERENCES dbo.fitfood_products(id),
        CONSTRAINT CK_ff_orderitem_values CHECK (quantity > 0 AND unit_price >= 0 AND line_total >= 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_payments', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_payments (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        order_id BIGINT NOT NULL,
        payment_method NVARCHAR(50) NOT NULL,
        amount DECIMAL(18,2) NOT NULL,
        paid_at DATETIME2(6) NULL,
        status NVARCHAR(50) NOT NULL CONSTRAINT DF_ff_payment_status DEFAULT (N'Chưa thanh toán'),
        transaction_code VARCHAR(100) NULL,
        CONSTRAINT FK_ff_payment_order FOREIGN KEY (order_id) REFERENCES dbo.fitfood_orders(id),
        CONSTRAINT CK_ff_payment_amount CHECK (amount >= 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_deliveries', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_deliveries (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        order_id BIGINT NOT NULL UNIQUE,
        receiver_name NVARCHAR(100) NOT NULL,
        receiver_phone VARCHAR(20) NOT NULL,
        delivery_address NVARCHAR(255) NOT NULL,
        status NVARCHAR(50) NOT NULL CONSTRAINT DF_ff_delivery_status DEFAULT (N'Chờ giao'),
        sent_at DATETIME2(6) NULL,
        delivered_at DATETIME2(6) NULL,
        note NVARCHAR(255) NULL,
        CONSTRAINT FK_ff_delivery_order FOREIGN KEY (order_id) REFERENCES dbo.fitfood_orders(id)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_invoices', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_invoices (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        order_id BIGINT NOT NULL UNIQUE,
        invoice_number VARCHAR(50) NOT NULL UNIQUE,
        issued_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_invoice_date DEFAULT (SYSDATETIME()),
        customer_name NVARCHAR(100) NULL,
        customer_phone VARCHAR(20) NULL,
        customer_address NVARCHAR(255) NULL,
        total DECIMAL(18,2) NOT NULL,
        status NVARCHAR(50) NOT NULL CONSTRAINT DF_ff_invoice_status DEFAULT (N'Đã lập'),
        CONSTRAINT FK_ff_invoice_order FOREIGN KEY (order_id) REFERENCES dbo.fitfood_orders(id),
        CONSTRAINT CK_ff_invoice_total CHECK (total >= 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_invoice_items', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_invoice_items (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        invoice_id BIGINT NOT NULL,
        product_id BIGINT NOT NULL,
        product_name NVARCHAR(150) NOT NULL,
        quantity INT NOT NULL,
        unit_price DECIMAL(18,2) NOT NULL,
        line_total DECIMAL(18,2) NOT NULL,
        CONSTRAINT FK_ff_invoiceitem_invoice FOREIGN KEY (invoice_id) REFERENCES dbo.fitfood_invoices(id),
        CONSTRAINT FK_ff_invoiceitem_product FOREIGN KEY (product_id) REFERENCES dbo.fitfood_products(id),
        CONSTRAINT CK_ff_invoiceitem_values CHECK (quantity > 0 AND unit_price >= 0 AND line_total >= 0)
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_support_tickets', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_support_tickets (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        user_id BIGINT NOT NULL,
        assigned_staff_id BIGINT NULL,
        title NVARCHAR(200) NOT NULL,
        content NVARCHAR(1000) NULL,
        status NVARCHAR(50) NOT NULL CONSTRAINT DF_ff_support_status DEFAULT (N'Chưa xử lý'),
        created_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_support_created DEFAULT (SYSDATETIME()),
        resolved_at DATETIME2(6) NULL,
        CONSTRAINT FK_ff_support_user FOREIGN KEY (user_id) REFERENCES dbo.fitfood_users(id),
        CONSTRAINT FK_ff_support_staff FOREIGN KEY (assigned_staff_id) REFERENCES dbo.fitfood_users(id)
    );
END;
GO

/* 04B. CHAT HO TRO KHACH HANG (USER VA ADMIN) */
IF OBJECT_ID(N'dbo.fitfood_support_messages', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_support_messages (
        id BIGINT IDENTITY(1,1) NOT NULL
            CONSTRAINT PK_fitfood_support_messages PRIMARY KEY,
        ticket_id BIGINT NOT NULL,
        sender_user_id BIGINT NOT NULL,
        sender_role VARCHAR(10) NOT NULL,
        content NVARCHAR(1000) NOT NULL,
        created_at DATETIME2(6) NOT NULL
            CONSTRAINT DF_ff_support_message_created DEFAULT (SYSDATETIME()),
        edited_at DATETIME2(6) NULL,
        is_recalled BIT NOT NULL
            CONSTRAINT DF_ff_support_messages_is_recalled DEFAULT (0),
        CONSTRAINT FK_ff_support_msg_ticket
            FOREIGN KEY (ticket_id) REFERENCES dbo.fitfood_support_tickets(id),
        CONSTRAINT FK_ff_support_msg_sender
            FOREIGN KEY (sender_user_id) REFERENCES dbo.fitfood_users(id),
        CONSTRAINT CK_ff_support_msg_role
            CHECK (sender_role IN ('USER', 'ADMIN')),
        CONSTRAINT CK_ff_support_msg_content
            CHECK (LEN(LTRIM(RTRIM(content))) > 0)
    );
END;
GO
IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE object_id = OBJECT_ID(N'dbo.fitfood_support_messages')
      AND name = N'IX_ff_support_msg_ticket_id'
)
BEGIN
    CREATE INDEX IX_ff_support_msg_ticket_id
        ON dbo.fitfood_support_messages(ticket_id, id DESC);
END;
GO

/* 04C. BIEN THE MON AN (FOOD VARIANTS) */
IF OBJECT_ID('dbo.food_variant_options', 'U') IS NOT NULL
    DROP TABLE dbo.food_variant_options;
IF OBJECT_ID('dbo.food_variant_groups', 'U') IS NOT NULL
    DROP TABLE dbo.food_variant_groups;
GO

CREATE TABLE dbo.food_variant_groups (
    id INT IDENTITY(1,1) PRIMARY KEY,
    food_id BIGINT NOT NULL,
    group_name NVARCHAR(100) NOT NULL,
    is_required BIT NOT NULL DEFAULT 1,
    allow_multiple BIT NOT NULL DEFAULT 0,
    max_select INT NOT NULL DEFAULT 1,
    sort_order INT NOT NULL DEFAULT 0,
    CONSTRAINT FK_VariantGroups_Food FOREIGN KEY (food_id)
        REFERENCES dbo.fitfood_products(id) ON DELETE CASCADE
);
GO

CREATE TABLE dbo.food_variant_options (
    id INT IDENTITY(1,1) PRIMARY KEY,
    group_id INT NOT NULL,
    option_name NVARCHAR(100) NOT NULL,
    extra_price DECIMAL(18, 2) NOT NULL DEFAULT 0,
    extra_calories INT NOT NULL DEFAULT 0,
    stock INT NULL CHECK (stock >= 0),
    is_default BIT NOT NULL DEFAULT 0,
    is_available BIT NOT NULL DEFAULT 1,
    CONSTRAINT FK_VariantOptions_Group FOREIGN KEY (group_id) 
        REFERENCES dbo.food_variant_groups(id) ON DELETE CASCADE
);
GO

/* 05. KHO HANG */
CREATE TABLE dbo.fitfood_inventory (
    product_id BIGINT NOT NULL CONSTRAINT PK_ff_inventory PRIMARY KEY,
    stock_quantity INT NOT NULL CONSTRAINT DF_ff_stock DEFAULT (0),
    reserved_quantity INT NOT NULL CONSTRAINT DF_ff_reserved DEFAULT (0),
    reorder_level INT NOT NULL CONSTRAINT DF_ff_reorder DEFAULT (5),
    updated_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_inv_update DEFAULT (SYSDATETIME()),
    CONSTRAINT FK_ff_inventory_product FOREIGN KEY (product_id) REFERENCES dbo.fitfood_products(id),
    CONSTRAINT CK_ff_inventory_qty CHECK (
        stock_quantity >= 0 AND reserved_quantity >= 0
        AND reserved_quantity <= stock_quantity AND reorder_level >= 0)
);
GO
CREATE TABLE dbo.fitfood_stock_movements (
    id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
    product_id BIGINT NOT NULL,
    changed_by_user_id BIGINT NULL,
    movement_type VARCHAR(20) NOT NULL,
    quantity INT NOT NULL,
    reason NVARCHAR(300) NULL,
    created_at DATETIME2(6) NOT NULL CONSTRAINT DF_ff_stockmov_time DEFAULT (SYSDATETIME()),
    CONSTRAINT FK_ff_stockmov_product FOREIGN KEY (product_id) REFERENCES dbo.fitfood_products(id),
    CONSTRAINT FK_ff_stockmov_user FOREIGN KEY (changed_by_user_id) REFERENCES dbo.fitfood_users(id),
    CONSTRAINT CK_ff_stockmov_qty CHECK (quantity > 0),
    CONSTRAINT CK_ff_stockmov_type CHECK (movement_type IN ('IN','OUT','ADJUST'))
);
GO
CREATE INDEX IX_ff_stockmov_product ON dbo.fitfood_stock_movements(product_id, created_at DESC);
GO

/* 06. THUC DON KHACH HANG & TU VAN DINH DUONG AI */
IF OBJECT_ID(N'dbo.fitfood_customer_meal_plans', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_customer_meal_plans (
        user_id BIGINT NOT NULL PRIMARY KEY,
        meal_plan_id BIGINT NOT NULL,
        selected_at DATETIME2(6) NOT NULL
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_customer_meal_plan_items', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_customer_meal_plan_items (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        meal_plan_id BIGINT NOT NULL,
        product_id BIGINT NOT NULL,
        slot_product_id BIGINT NOT NULL,
        user_id BIGINT NOT NULL
    );
END;
GO
IF OBJECT_ID(N'dbo.fitfood_nutrition_conversations', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fitfood_nutrition_conversations (
        id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
        answer NVARCHAR(MAX) NULL,
        question NVARCHAR(MAX) NULL,
        user_id BIGINT NOT NULL
    );
END;
GO

