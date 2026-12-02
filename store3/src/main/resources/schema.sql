CREATE TABLE IF NOT EXISTS users (
  id INT AUTO_INCREMENT PRIMARY KEY,
  username VARCHAR(50) UNIQUE,
  password VARCHAR(100),
  role ENUM('ADMIN','STAFF','CUSTOMER'),
  status ENUM('ACTIVE','SUSPENDED') DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS products (
  id INT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100),
  category VARCHAR(50),
  brand VARCHAR(50),
  price DOUBLE,
  cost_price DOUBLE DEFAULT 0,
  stock INT,
  battery INT,
  camera VARCHAR(20),
  storage INT,
  rating DOUBLE,
  shelf_life_days INT DEFAULT 365,
  reorder_level INT DEFAULT 5,
  min_order_qty INT DEFAULT 1,
  last_stock_in TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  -- Row version for the optimistic reservation strategy. Existing databases:
  -- ALTER TABLE products ADD COLUMN version INT NOT NULL DEFAULT 0;
  version INT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS orders (
  id INT AUTO_INCREMENT PRIMARY KEY,
  customer_id INT,
  product_id INT,
  quantity INT,
  total DOUBLE,
  date TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  -- PENDING: stock reserved, payment not settled. COMPLETED: paid. CANCELLED: payment
  -- declined, failed or timed out; its stock has been returned. Only COMPLETED counts as a sale.
  status ENUM('PENDING','COMPLETED','CANCELLED') DEFAULT 'COMPLETED',
  -- Existing databases:
  -- ALTER TABLE orders ADD COLUMN payment_method VARCHAR(20), ADD COLUMN payment_reference VARCHAR(64),
  --   ADD INDEX idx_orders_status_date (status, date);
  payment_method VARCHAR(20),
  payment_reference VARCHAR(64),
  INDEX idx_orders_status_date (status, date)
);

-- New tables for advanced features
CREATE TABLE IF NOT EXISTS suppliers (
  id INT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL UNIQUE,
  contact_person VARCHAR(100),
  email VARCHAR(100),
  phone VARCHAR(20),
  address VARCHAR(255),
  status ENUM('ACTIVE','INACTIVE') DEFAULT 'ACTIVE',
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS audit_logs (
  id INT AUTO_INCREMENT PRIMARY KEY,
  action_type VARCHAR(50),
  entity_type VARCHAR(50),
  entity_id INT,
  old_value VARCHAR(500),
  new_value VARCHAR(500),
  performed_by INT,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (performed_by) REFERENCES users(id)
);

CREATE TABLE IF NOT EXISTS production_orders (
  id INT AUTO_INCREMENT PRIMARY KEY,
  product_id INT NOT NULL,
  quantity INT NOT NULL,
  status ENUM('PENDING','IN_PROGRESS','COMPLETED','CANCELLED') DEFAULT 'PENDING',
  reason VARCHAR(100),
  supplier_id INT,
  requested_by INT,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  completed_at TIMESTAMP,
  FOREIGN KEY (product_id) REFERENCES products(id),
  FOREIGN KEY (supplier_id) REFERENCES suppliers(id),
  FOREIGN KEY (requested_by) REFERENCES users(id)
);

CREATE TABLE IF NOT EXISTS alert_notifications (
  id INT AUTO_INCREMENT PRIMARY KEY,
  product_id INT NOT NULL,
  alert_type VARCHAR(50),
  severity ENUM('LOW','MEDIUM','HIGH','CRITICAL') DEFAULT 'MEDIUM',
  message VARCHAR(500),
  is_resolved BOOLEAN DEFAULT FALSE,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  resolved_at TIMESTAMP,
  FOREIGN KEY (product_id) REFERENCES products(id)
);

CREATE TABLE IF NOT EXISTS sales_analytics (
  id INT AUTO_INCREMENT PRIMARY KEY,
  product_id INT NOT NULL,
  sales_date DATE,
  quantity_sold INT,
  revenue DOUBLE,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (product_id) REFERENCES products(id)
);

-- One row per Idempotency-Key sent with POST /api/orders. Written in the same
-- transaction as the order, so a key is recorded if and only if its order is.
CREATE TABLE IF NOT EXISTS idempotency_keys (
  idem_key VARCHAR(100) PRIMARY KEY,
  request_hash CHAR(64) NOT NULL,
  response JSON,
  order_id INT,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
