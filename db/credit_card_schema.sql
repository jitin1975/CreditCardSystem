-- Credit Card Transaction Management System
-- 3NF Relational Schema with 12+ Tables
-- ACID-compliant design for payment, billing, and reward workflows

-- 1. Users/Cardholder Base Table
CREATE TABLE users (
    user_id INT PRIMARY KEY AUTO_INCREMENT,
    first_name VARCHAR(50) NOT NULL,
    last_name VARCHAR(50) NOT NULL,
    email VARCHAR(100) UNIQUE NOT NULL,
    phone VARCHAR(15) NOT NULL,
    date_of_birth DATE NOT NULL,
    address VARCHAR(255) NOT NULL,
    city VARCHAR(50) NOT NULL,
    state VARCHAR(50) NOT NULL,
    zip_code VARCHAR(10) NOT NULL,
    country VARCHAR(50) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_email (email),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Credit Card Accounts
CREATE TABLE credit_cards (
    card_id INT PRIMARY KEY AUTO_INCREMENT,
    user_id INT NOT NULL,
    card_number VARCHAR(19) NOT NULL UNIQUE,
    card_holder_name VARCHAR(100) NOT NULL,
    card_type ENUM('Visa', 'Mastercard', 'AmEx') NOT NULL,
    expiry_month INT NOT NULL,
    expiry_year INT NOT NULL,
    cvv VARCHAR(4) NOT NULL,
    credit_limit DECIMAL(12, 2) NOT NULL,
    current_balance DECIMAL(12, 2) DEFAULT 0.00,
    available_credit DECIMAL(12, 2) NOT NULL,
    status ENUM('Active', 'Inactive', 'Blocked', 'Expired') DEFAULT 'Active',
    issued_date DATE NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_user_id (user_id),
    INDEX idx_card_number (card_number),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. Merchants
CREATE TABLE merchants (
    merchant_id INT PRIMARY KEY AUTO_INCREMENT,
    merchant_name VARCHAR(100) NOT NULL,
    merchant_code VARCHAR(20) UNIQUE NOT NULL,
    category_id INT NOT NULL,
    city VARCHAR(50) NOT NULL,
    country VARCHAR(50) NOT NULL,
    contact_email VARCHAR(100),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (category_id) REFERENCES categories(category_id),
    INDEX idx_merchant_code (merchant_code),
    INDEX idx_category_id (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Merchant Categories
CREATE TABLE categories (
    category_id INT PRIMARY KEY AUTO_INCREMENT,
    category_name VARCHAR(50) NOT NULL UNIQUE,
    description VARCHAR(255),
    rewards_multiplier DECIMAL(3, 2) DEFAULT 1.0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. Transactions (Core Table)
CREATE TABLE transactions (
    transaction_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    merchant_id INT NOT NULL,
    transaction_amount DECIMAL(12, 2) NOT NULL,
    transaction_date DATETIME NOT NULL,
    transaction_type ENUM('Purchase', 'Refund', 'Chargeback') DEFAULT 'Purchase',
    status ENUM('Pending', 'Completed', 'Failed', 'Reversed') DEFAULT 'Pending',
    description VARCHAR(255),
    reference_number VARCHAR(50) UNIQUE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE RESTRICT,
    FOREIGN KEY (merchant_id) REFERENCES merchants(merchant_id),
    INDEX idx_card_id (card_id),
    INDEX idx_merchant_id (merchant_id),
    INDEX idx_transaction_date (transaction_date),
    INDEX idx_status (status),
    INDEX idx_reference_number (reference_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. Billing Cycles
CREATE TABLE billing_cycles (
    billing_cycle_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    cycle_start_date DATE NOT NULL,
    cycle_end_date DATE NOT NULL,
    statement_date DATE NOT NULL,
    due_date DATE NOT NULL,
    total_purchases DECIMAL(12, 2) DEFAULT 0.00,
    total_fees DECIMAL(12, 2) DEFAULT 0.00,
    total_credits DECIMAL(12, 2) DEFAULT 0.00,
    minimum_payment DECIMAL(12, 2) NOT NULL,
    total_balance DECIMAL(12, 2) NOT NULL,
    status ENUM('Open', 'Closed', 'Settled') DEFAULT 'Open',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE CASCADE,
    INDEX idx_card_id (card_id),
    INDEX idx_due_date (due_date),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Payments
CREATE TABLE payments (
    payment_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    billing_cycle_id INT NOT NULL,
    payment_amount DECIMAL(12, 2) NOT NULL,
    payment_date DATETIME NOT NULL,
    payment_method ENUM('Online', 'Check', 'ACH', 'Wire') NOT NULL,
    status ENUM('Pending', 'Completed', 'Failed', 'Reversed') DEFAULT 'Pending',
    confirmation_number VARCHAR(50) UNIQUE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE RESTRICT,
    FOREIGN KEY (billing_cycle_id) REFERENCES billing_cycles(billing_cycle_id),
    INDEX idx_card_id (card_id),
    INDEX idx_billing_cycle_id (billing_cycle_id),
    INDEX idx_payment_date (payment_date),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. Rewards Program
CREATE TABLE rewards_points (
    reward_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    points_earned DECIMAL(10, 2) NOT NULL,
    points_redeemed DECIMAL(10, 2) DEFAULT 0.00,
    current_balance DECIMAL(10, 2) NOT NULL,
    transaction_id INT,
    earned_date DATETIME NOT NULL,
    expiry_date DATE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE CASCADE,
    FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id) ON DELETE SET NULL,
    INDEX idx_card_id (card_id),
    INDEX idx_expiry_date (expiry_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 9. Redemptions
CREATE TABLE redemptions (
    redemption_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    reward_id INT NOT NULL,
    points_redeemed DECIMAL(10, 2) NOT NULL,
    redemption_value DECIMAL(12, 2) NOT NULL,
    redemption_date DATETIME NOT NULL,
    redemption_type ENUM('Cashback', 'Statement_Credit', 'Gift_Card', 'Transfer') DEFAULT 'Cashback',
    status ENUM('Pending', 'Completed', 'Cancelled') DEFAULT 'Pending',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE CASCADE,
    FOREIGN KEY (reward_id) REFERENCES rewards_points(reward_id) ON DELETE RESTRICT,
    INDEX idx_card_id (card_id),
    INDEX idx_redemption_date (redemption_date),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 10. Fees
CREATE TABLE fees (
    fee_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    billing_cycle_id INT NOT NULL,
    fee_type ENUM('Annual_Fee', 'Late_Fee', 'Over_Limit_Fee', 'Foreign_Transaction_Fee') NOT NULL,
    fee_amount DECIMAL(10, 2) NOT NULL,
    fee_date DATE NOT NULL,
    description VARCHAR(255),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE CASCADE,
    FOREIGN KEY (billing_cycle_id) REFERENCES billing_cycles(billing_cycle_id),
    INDEX idx_card_id (card_id),
    INDEX idx_fee_date (fee_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 11. Account Statements
CREATE TABLE account_statements (
    statement_id INT PRIMARY KEY AUTO_INCREMENT,
    billing_cycle_id INT NOT NULL,
    card_id INT NOT NULL,
    statement_date DATE NOT NULL,
    previous_balance DECIMAL(12, 2),
    total_charges DECIMAL(12, 2),
    total_payments DECIMAL(12, 2),
    total_fees DECIMAL(12, 2),
    new_balance DECIMAL(12, 2),
    minimum_payment DECIMAL(12, 2),
    due_date DATE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (billing_cycle_id) REFERENCES billing_cycles(billing_cycle_id),
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE CASCADE,
    INDEX idx_card_id (card_id),
    INDEX idx_statement_date (statement_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 12. Audit Log (for ACID compliance and debugging)
CREATE TABLE audit_log (
    log_id INT PRIMARY KEY AUTO_INCREMENT,
    table_name VARCHAR(50) NOT NULL,
    operation ENUM('INSERT', 'UPDATE', 'DELETE') NOT NULL,
    record_id INT NOT NULL,
    old_value JSON,
    new_value JSON,
    user_id INT,
    operation_date TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_table_name (table_name),
    INDEX idx_operation_date (operation_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 13. Transaction Locks (for concurrency control)
CREATE TABLE transaction_locks (
    lock_id INT PRIMARY KEY AUTO_INCREMENT,
    card_id INT NOT NULL,
    transaction_id INT,
    lock_type ENUM('Read', 'Write') NOT NULL,
    acquired_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    released_at TIMESTAMP NULL,
    FOREIGN KEY (card_id) REFERENCES credit_cards(card_id) ON DELETE CASCADE,
    FOREIGN KEY (transaction_id) REFERENCES transactions(transaction_id) ON DELETE SET NULL,
    INDEX idx_card_id (card_id),
    INDEX idx_acquired_at (acquired_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Strategic Indexes for Performance Optimization
CREATE INDEX idx_transactions_card_date ON transactions(card_id, transaction_date DESC);
CREATE INDEX idx_billing_card_cycle ON billing_cycles(card_id, cycle_start_date DESC);
CREATE INDEX idx_payments_card_cycle ON payments(card_id, billing_cycle_id);
CREATE INDEX idx_rewards_card_date ON rewards_points(card_id, earned_date DESC);
CREATE INDEX idx_statements_card_date ON account_statements(card_id, statement_date DESC);
