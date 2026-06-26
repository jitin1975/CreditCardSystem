package com.creditcard.transaction;

import java.sql.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.*;
import java.util.logging.*;

/**
 * CreditCardTransactionManager
 * Handles ACID-compliant payment, billing, and reward workflows
 * Manages concurrent transactions with proper locking and consistency checks
 */
public class CreditCardTransactionManager {
    
    private static final Logger logger = Logger.getLogger(CreditCardTransactionManager.class.getName());
    private Connection connection;
    private final int LOCK_TIMEOUT_MS = 5000;
    
    public CreditCardTransactionManager(Connection conn) {
        this.connection = conn;
    }
    
    /**
     * Process a purchase transaction with ACID guarantees
     * - Validates card and merchant
     * - Updates balance and available credit
     * - Logs transaction
     * - Triggers reward calculation
     */
    public TransactionResult processPurchase(int cardId, int merchantId, 
                                            BigDecimal amount, String description) 
            throws SQLException {
        
        connection.setAutoCommit(false);
        Savepoint sp1 = null;
        
        try {
            sp1 = connection.setSavepoint("purchase_start");
            
            // 1. Acquire write lock on card
            acquireLock(cardId, "Write");
            
            // 2. Validate card status and credit limit
            CardValidation validation = validateCard(cardId, amount);
            if (!validation.isValid) {
                throw new SQLException("Card validation failed: " + validation.reason);
            }
            
            // 3. Insert transaction record
            int transactionId = insertTransaction(cardId, merchantId, amount, description);
            
            // 4. Update card balance and available credit (atomic update)
            updateCardBalance(cardId, amount, true);
            
            // 5. Calculate and add rewards points
            BigDecimal rewardsPoints = calculateRewards(merchantId, amount);
            addRewardsPoints(cardId, transactionId, rewardsPoints);
            
            // 6. Commit transaction
            connection.commit();
            logger.info("Purchase transaction " + transactionId + " completed successfully");
            
            return new TransactionResult(true, transactionId, "Purchase processed", null);
            
        } catch (SQLException e) {
            if (sp1 != null) {
                connection.rollback(sp1);
            } else {
                connection.rollback();
            }
            logger.severe("Purchase transaction failed: " + e.getMessage());
            return new TransactionResult(false, -1, "Purchase failed", e);
        } finally {
            connection.setAutoCommit(true);
            releaseLock(cardId);
        }
    }
    
    /**
     * Process payment with ACID guarantees
     * - Validates payment amount
     * - Updates billing cycle
     * - Records payment
     * - Triggers statement generation
     */
    public TransactionResult processPayment(int cardId, int billingCycleId, 
                                           BigDecimal paymentAmount, String paymentMethod) 
            throws SQLException {
        
        connection.setAutoCommit(false);
        
        try {
            // 1. Acquire write lock
            acquireLock(cardId, "Write");
            
            // 2. Validate billing cycle
            BillingValidation validation = validateBillingCycle(billingCycleId, cardId);
            if (!validation.isValid) {
                throw new SQLException("Billing validation failed: " + validation.reason);
            }
            
            // 3. Insert payment record
            int paymentId = insertPayment(cardId, billingCycleId, paymentAmount, paymentMethod);
            
            // 4. Update card balance (atomic update)
            updateCardBalance(cardId, paymentAmount, false);
            
            // 5. Update billing cycle status
            updateBillingCycle(billingCycleId, paymentAmount);
            
            // 6. Check if cycle should be closed
            if (shouldCloseCycle(billingCycleId)) {
                closeBillingCycle(billingCycleId);
            }
            
            // 7. Commit
            connection.commit();
            logger.info("Payment " + paymentId + " processed successfully");
            
            return new TransactionResult(true, paymentId, "Payment accepted", null);
            
        } catch (SQLException e) {
            connection.rollback();
            logger.severe("Payment processing failed: " + e.getMessage());
            return new TransactionResult(false, -1, "Payment failed", e);
        } finally {
            connection.setAutoCommit(true);
            releaseLock(cardId);
        }
    }
    
    /**
     * Process reward redemption (e.g., cashback, statement credit)
     */
    public TransactionResult redeemRewards(int cardId, BigDecimal pointsToRedeem, String redeemType) 
            throws SQLException {
        
        connection.setAutoCommit(false);
        
        try {
            acquireLock(cardId, "Write");
            
            // 1. Check available reward points
            BigDecimal availablePoints = getAvailableRewardPoints(cardId);
            if (availablePoints.compareTo(pointsToRedeem) < 0) {
                throw new SQLException("Insufficient reward points. Available: " + availablePoints);
            }
            
            // 2. Calculate redemption value (typically 1 point = $0.01)
            BigDecimal redemptionValue = pointsToRedeem.multiply(new BigDecimal("0.01"));
            
            // 3. Insert redemption record
            int redemptionId = insertRedemption(cardId, pointsToRedeem, redemptionValue, redeemType);
            
            // 4. Update card balance based on redemption type
            if ("Cashback".equals(redeemType)) {
                updateCardBalance(cardId, redemptionValue.negate(), false);
            } else if ("Statement_Credit".equals(redeemType)) {
                // Statement credit is applied in next billing cycle
                addStatementCredit(cardId, redemptionValue);
            }
            
            // 5. Deduct points from rewards
            deductRewardPoints(cardId, pointsToRedeem);
            
            connection.commit();
            logger.info("Reward redemption " + redemptionId + " processed");
            
            return new TransactionResult(true, redemptionId, "Rewards redeemed: $" + redemptionValue, null);
            
        } catch (SQLException e) {
            connection.rollback();
            logger.severe("Reward redemption failed: " + e.getMessage());
            return new TransactionResult(false, -1, "Redemption failed", e);
        } finally {
            connection.setAutoCommit(true);
            releaseLock(cardId);
        }
    }
    
    // ========== HELPER METHODS ==========
    
    private CardValidation validateCard(int cardId, BigDecimal amount) throws SQLException {
        String sql = "SELECT status, credit_limit, available_credit, expiry_month, expiry_year " +
                     "FROM credit_cards WHERE card_id = ? FOR UPDATE";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (!rs.next()) {
                    return new CardValidation(false, "Card not found");
                }
                
                String status = rs.getString("status");
                if (!"Active".equals(status)) {
                    return new CardValidation(false, "Card status: " + status);
                }
                
                BigDecimal creditLimit = rs.getBigDecimal("credit_limit");
                BigDecimal availableCredit = rs.getBigDecimal("available_credit");
                
                if (amount.compareTo(availableCredit) > 0) {
                    return new CardValidation(false, "Exceeds available credit");
                }
                
                return new CardValidation(true, "Valid");
            }
        }
    }
    
    private BillingValidation validateBillingCycle(int billingCycleId, int cardId) throws SQLException {
        String sql = "SELECT card_id, status, due_date FROM billing_cycles WHERE billing_cycle_id = ? FOR UPDATE";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, billingCycleId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (!rs.next()) {
                    return new BillingValidation(false, "Billing cycle not found");
                }
                
                if (rs.getInt("card_id") != cardId) {
                    return new BillingValidation(false, "Cycle doesn't belong to card");
                }
                
                if ("Settled".equals(rs.getString("status"))) {
                    return new BillingValidation(false, "Cycle already settled");
                }
                
                return new BillingValidation(true, "Valid");
            }
        }
    }
    
    private int insertTransaction(int cardId, int merchantId, BigDecimal amount, String description) throws SQLException {
        String sql = "INSERT INTO transactions (card_id, merchant_id, transaction_amount, " +
                     "transaction_date, transaction_type, status, description) " +
                     "VALUES (?, ?, ?, NOW(), 'Purchase', 'Completed', ?)";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            pstmt.setInt(1, cardId);
            pstmt.setInt(2, merchantId);
            pstmt.setBigDecimal(3, amount);
            pstmt.setString(4, description);
            
            pstmt.executeUpdate();
            try (ResultSet rs = pstmt.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
    
    private int insertPayment(int cardId, int billingCycleId, BigDecimal amount, String method) throws SQLException {
        String sql = "INSERT INTO payments (card_id, billing_cycle_id, payment_amount, " +
                     "payment_date, payment_method, status) " +
                     "VALUES (?, ?, ?, NOW(), ?, 'Completed')";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            pstmt.setInt(1, cardId);
            pstmt.setInt(2, billingCycleId);
            pstmt.setBigDecimal(3, amount);
            pstmt.setString(4, method);
            
            pstmt.executeUpdate();
            try (ResultSet rs = pstmt.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
    
    private void updateCardBalance(int cardId, BigDecimal amount, boolean isCharge) throws SQLException {
        String sql = "UPDATE credit_cards SET " +
                     "current_balance = current_balance " + (isCharge ? "+" : "-") + " ?, " +
                     "available_credit = credit_limit - (current_balance " + (isCharge ? "+" : "-") + " ?) " +
                     "WHERE card_id = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setBigDecimal(1, amount);
            pstmt.setBigDecimal(2, amount);
            pstmt.setInt(3, cardId);
            pstmt.executeUpdate();
        }
    }
    
    private BigDecimal calculateRewards(int merchantId, BigDecimal amount) throws SQLException {
        String sql = "SELECT m.category_id, c.rewards_multiplier FROM merchants m " +
                     "JOIN categories c ON m.category_id = c.category_id WHERE m.merchant_id = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, merchantId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    BigDecimal multiplier = rs.getBigDecimal("rewards_multiplier");
                    return amount.multiply(multiplier);
                }
                return amount.multiply(new BigDecimal("1.0")); // Default 1x
            }
        }
    }
    
    private void addRewardsPoints(int cardId, int transactionId, BigDecimal points) throws SQLException {
        String sql = "INSERT INTO rewards_points (card_id, points_earned, current_balance, " +
                     "transaction_id, earned_date, expiry_date) " +
                     "VALUES (?, ?, ?, ?, NOW(), DATE_ADD(NOW(), INTERVAL 3 YEAR))";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            pstmt.setBigDecimal(2, points);
            pstmt.setBigDecimal(3, points);
            pstmt.setInt(4, transactionId);
            pstmt.executeUpdate();
        }
    }
    
    private void updateBillingCycle(int billingCycleId, BigDecimal paymentAmount) throws SQLException {
        String sql = "UPDATE billing_cycles SET total_balance = total_balance - ? " +
                     "WHERE billing_cycle_id = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setBigDecimal(1, paymentAmount);
            pstmt.setInt(2, billingCycleId);
            pstmt.executeUpdate();
        }
    }
    
    private boolean shouldCloseCycle(int billingCycleId) throws SQLException {
        String sql = "SELECT total_balance FROM billing_cycles WHERE billing_cycle_id = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, billingCycleId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getBigDecimal("total_balance").compareTo(BigDecimal.ZERO) <= 0;
                }
                return false;
            }
        }
    }
    
    private void closeBillingCycle(int billingCycleId) throws SQLException {
        String sql = "UPDATE billing_cycles SET status = 'Settled' WHERE billing_cycle_id = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, billingCycleId);
            pstmt.executeUpdate();
        }
    }
    
    private void acquireLock(int cardId, String lockType) throws SQLException {
        String sql = "INSERT INTO transaction_locks (card_id, lock_type, acquired_at) VALUES (?, ?, NOW())";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            pstmt.setString(2, lockType);
            pstmt.executeUpdate();
        }
    }
    
    private void releaseLock(int cardId) throws SQLException {
        String sql = "UPDATE transaction_locks SET released_at = NOW() WHERE card_id = ? AND released_at IS NULL";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            pstmt.executeUpdate();
        }
    }
    
    private BigDecimal getAvailableRewardPoints(int cardId) throws SQLException {
        String sql = "SELECT SUM(current_balance) as total FROM rewards_points " +
                     "WHERE card_id = ? AND expiry_date > NOW()";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next() && rs.getBigDecimal("total") != null) {
                    return rs.getBigDecimal("total");
                }
                return BigDecimal.ZERO;
            }
        }
    }
    
    private int insertRedemption(int cardId, BigDecimal points, BigDecimal value, String type) throws SQLException {
        String sql = "INSERT INTO redemptions (card_id, reward_id, points_redeemed, " +
                     "redemption_value, redemption_date, redemption_type, status) " +
                     "VALUES (?, (SELECT reward_id FROM rewards_points WHERE card_id = ? LIMIT 1), ?, ?, NOW(), ?, 'Completed')";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            pstmt.setInt(1, cardId);
            pstmt.setInt(2, cardId);
            pstmt.setBigDecimal(3, points);
            pstmt.setBigDecimal(4, value);
            pstmt.setString(5, type);
            
            pstmt.executeUpdate();
            try (ResultSet rs = pstmt.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
    
    private void deductRewardPoints(int cardId, BigDecimal points) throws SQLException {
        String sql = "UPDATE rewards_points SET current_balance = current_balance - ? " +
                     "WHERE card_id = ? AND expiry_date > NOW() ORDER BY earned_date LIMIT 1";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setBigDecimal(1, points);
            pstmt.setInt(2, cardId);
            pstmt.executeUpdate();
        }
    }
    
    private void addStatementCredit(int cardId, BigDecimal credit) throws SQLException {
        String sql = "INSERT INTO fees (card_id, billing_cycle_id, fee_type, fee_amount, fee_date) " +
                     "SELECT ?, billing_cycle_id, 'Statement_Credit', ?, NOW() " +
                     "FROM billing_cycles WHERE card_id = ? AND status = 'Open' LIMIT 1";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            pstmt.setBigDecimal(2, credit.negate());
            pstmt.setInt(3, cardId);
            pstmt.executeUpdate();
        }
    }
    
    // ========== INNER CLASSES ==========
    
    static class CardValidation {
        boolean isValid;
        String reason;
        
        CardValidation(boolean isValid, String reason) {
            this.isValid = isValid;
            this.reason = reason;
        }
    }
    
    static class BillingValidation {
        boolean isValid;
        String reason;
        
        BillingValidation(boolean isValid, String reason) {
            this.isValid = isValid;
            this.reason = reason;
        }
    }
    
    static class TransactionResult {
        boolean success;
        int transactionId;
        String message;
        Exception error;
        
        TransactionResult(boolean success, int transactionId, String message, Exception error) {
            this.success = success;
            this.transactionId = transactionId;
            this.message = message;
            this.error = error;
        }
    }
}
