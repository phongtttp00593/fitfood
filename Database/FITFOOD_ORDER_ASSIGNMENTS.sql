USE FITFOOD;
GO

IF COL_LENGTH(N'dbo.fitfood_orders', N'assigned_staff_id') IS NULL
BEGIN
    ALTER TABLE dbo.fitfood_orders ADD assigned_staff_id BIGINT NULL;
END;
GO

IF NOT EXISTS (
    SELECT 1 FROM sys.foreign_keys WHERE name = N'FK_ff_order_staff'
)
BEGIN
    ALTER TABLE dbo.fitfood_orders
        ADD CONSTRAINT FK_ff_order_staff
        FOREIGN KEY (assigned_staff_id) REFERENCES dbo.fitfood_users(id);
END;
GO

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE object_id = OBJECT_ID(N'dbo.fitfood_orders')
      AND name = N'IX_ff_order_assigned_staff'
)
BEGIN
    CREATE INDEX IX_ff_order_assigned_staff
        ON dbo.fitfood_orders(assigned_staff_id, placed_at DESC);
END;
GO
