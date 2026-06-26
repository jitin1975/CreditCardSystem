package com.creditcard;

import org.junit.*;
import java.sql.*;
import java.math.BigDecimal;
import java.util.concurrent.*;

/**
 * CreditCardTransactionManagerTest
 * Unit tests for ACID compliance, concurrency, and transaction workflows
 */
public class CreditCardTransactionManagerTest {
    
    private static Connection connection;
    private CreditCardTransactionManager manager;
    
    /**
     * Setup: Called ONCE before all tests
     * Creates database connection and initializes test data
     */
    @BeforeClass
    public static void setUpClass() throws SQLException {
        // Connect to test database
        String url = "jdbc:mysql://localhost:3306/creditcard_test";
        String user = "root";
        String password = "password";  // Change to your password
        
        connection = DriverManager.getConnection(url, user, password);
        
        // Create test tables (optional: run schema.sql first)
        System.out.println("✓ Test database connected");
    }
    
    /**
     * Setup: Called BEFORE EACH test
     * Creates fresh test data
     */
    @Before
    public void setUp() throws SQLException {
        manager = new CreditCardTransactionManager(connection);
        
        // Insert test user
        insertTestUser(1, "John Doe", "john@example.com");
        
        // Insert test card with $5000 credit limit
        insertTestCard(1, 1, "4532123456789012", new BigDecimal("5000.00"));
        
        // Insert test merchant
        insertTestMerchant(1, "Starbucks", 1);  // Category 1 = Food & Dining
        
        // Insert test category with 1x rewards multiplier
        insertTestCategory(1, "Food & Dining", new BigDecimal("1.0"));
        
        System.out.println("✓ Test data initialized");
    }
    
    /**
     * Cleanup: Called AFTER EACH test
     * Rolls back changes
     */
    @After
    public void tearDown() throws SQLException {
        // Clear test data
        connection.createStatement().execute("DELETE FROM transactions WHERE card_id IN (SELECT card_id FROM credit_cards WHERE user_id = 1)");
        connection.createStatement().execute("DELETE FROM credit_cards WHERE user_id = 1");
        connection.createStatement().execute("DELETE FROM users WHERE user_id = 1");
        connection.createStatement().execute("DELETE FROM merchants WHERE merchant_id = 1");
        connection.commit();
        
        System.out.println("✓ Test data cleaned up");
    }
    
    /**
     * Cleanup: Called AFTER ALL tests
     * Closes database connection
     */
    @AfterClass
    public static void tearDownClass() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
            System.out.println("✓ Database connection closed");
        }
    }
    
    // ============================================
    // TEST 1: VALID PURCHASE PROCESSING
    // ============================================
    @Test
    public void testProcessPurchase_ValidCard_Success() throws SQLException {
        System.out.println("\n[TEST 1] Valid Purchase Processing");
        
        TransactionResult result = manager.processPurchase(
            1,                              // cardId
            1,                              // merchantId
            new BigDecimal("99.99"),        // amount
            "Coffee at Starbucks"           // description
        );
        
        // Verify success
        Assert.assertTrue("Purchase should succeed", result.success);
        Assert.assertEquals("Should return transaction ID", 1, result.transactionId > 0 ? 1 : 0);
        Assert.assertTrue("Message should contain 'processed'", 
            result.message.toLowerCase().contains("process"));
        
        // Verify card balance updated
        BigDecimal newBalance = getCardBalance(1);
        Assert.assertEquals("Balance should be 4900.01", 
            new BigDecimal("4900.01"), newBalance);
        
        System.out.println("✓ Purchase successful, balance updated correctly");
    }
    
    // ============================================
    // TEST 2: EXCEEDED CREDIT LIMIT
    // ============================================
    @Test
    public void testProcessPurchase_ExceededCredit_Fails() throws SQLException {
        System.out.println("\n[TEST 2] Exceeded Credit Limit");
        
        TransactionResult result = manager.processPurchase(
            1,
            1,
            new BigDecimal("6000.00"),  // Exceeds $5000 limit
            "Too expensive"
        );
        
        // Verify failure
        Assert.assertFalse("Purchase should fail", result.success);
        Assert.assertTrue("Error should mention credit", 
            result.message.toLowerCase().contains("credit"));
        
        // Verify balance NOT changed
        BigDecimal balance = getCardBalance(1);
        Assert.assertEquals("Balance should remain 5000.00", 
            new BigDecimal("5000.00"), balance);
        
        System.out.println("✓ Credit limit check working correctly");
    }
    
    // ============================================
    // TEST 3: INACTIVE CARD REJECTION
    // ============================================
    @Test
    public void testProcessPurchase_InactiveCard_Fails() throws SQLException {
        System.out.println("\n[TEST 3] Inactive Card Rejection");
        
        // Update card status to Inactive
        connection.createStatement().execute(
            "UPDATE credit_cards SET status = 'Inactive' WHERE card_id = 1"
        );
        connection.commit();
        
        TransactionResult result = manager.processPurchase(
            1, 1, new BigDecimal("100.00"), "Test"
        );
        
        // Verify failure
        Assert.assertFalse("Should fail for inactive card", result.success);
        Assert.assertTrue("Error should mention status", 
            result.message.toLowerCase().contains("status"));
        
        System.out.println("✓ Inactive card blocked correctly");
    }
    
    // ============================================
    // TEST 4: REWARD POINTS CALCULATION
    // ============================================
    @Test
    public void testProcessPurchase_RewardsCalculated() throws SQLException {
        System.out.println("\n[TEST 4] Reward Points Calculation");
        
        BigDecimal purchaseAmount = new BigDecimal("100.00");
        TransactionResult result = manager.processPurchase(
            1, 1, purchaseAmount, "Test rewards"
        );
        
        Assert.assertTrue("Purchase should succeed", result.success);
        
        // Verify rewards points added
        // For 1x multiplier: 100 * 1.0 = 100 points
        BigDecimal rewardsPoints = getRewardPoints(1);
        Assert.assertEquals("Should earn 100 points", 
            new BigDecimal("100.00"), rewardsPoints);
        
        System.out.println("✓ Reward points calculated correctly");
    }
    
    // ============================================
    // TEST 5: CONCURRENT TRANSACTIONS - NO RACE CONDITIONS
    // ============================================
    @Test
    public void testProcessPurchase_ConcurrentTransactions_ConsistencyMaintained() 
            throws SQLException, InterruptedException {
        System.out.println("\n[TEST 5] Concurrent Transactions (100 threads)");
        
        int numThreads = 100;
        BigDecimal purchasePerThread = new BigDecimal("10.00");  // 100 * $10 = $1000
        
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        
        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                try {
                    manager.processPurchase(
                        1, 1, purchasePerThread, "Concurrent test"
                    );
                } catch (SQLException e) {
                    e.printStackTrace();
                }
            });
        }
        
        executor.shutdown();
        boolean completed = executor.awaitTermination(30, TimeUnit.SECONDS);
        Assert.assertTrue("All threads should complete", completed);
        
        // Verify final balance: 5000 - 1000 = 4000
        BigDecimal finalBalance = getCardBalance(1);
        Assert.assertEquals("Balance should be exactly 4000.00", 
            new BigDecimal("4000.00"), finalBalance);
        
        System.out.println("✓ Concurrent transactions handled safely (0 race conditions)");
    }
    
    // ============================================
    // TEST 6: PAYMENT PROCESSING
    // ============================================
    @Test
    public void testProcessPayment_ValidPayment_Success() throws SQLException {
        System.out.println("\n[TEST 6] Payment Processing");
        
        // First, make a purchase to create a billing cycle
        manager.processPurchase(1, 1, new BigDecimal("500.00"), "Initial charge");
        
        // Create billing cycle (manually for testing)
        int billingCycleId = insertTestBillingCycle(1, new BigDecimal("500.00"));
        
        // Process payment
        TransactionResult result = manager.processPayment(
            1,                          // cardId
            billingCycleId,             // billingCycleId
            new BigDecimal("500.00"),   // paymentAmount
            "Online"                    // paymentMethod
        );
        
        Assert.assertTrue("Payment should succeed", result.success);
        
        // Verify balance updated (5000 - 500 + 500 payment = 5000)
        BigDecimal balance = getCardBalance(1);
        Assert.assertEquals("Balance should be 5000.00 after payment", 
            new BigDecimal("5000.00"), balance);
        
        System.out.println("✓ Payment processed and balance updated");
    }
    
    // ============================================
    // TEST 7: REWARD REDEMPTION
    // ============================================
    @Test
    public void testRedeemRewards_ValidRedemption_Success() throws SQLException {
        System.out.println("\n[TEST 7] Reward Redemption");
        
        // Earn rewards first
        manager.processPurchase(1, 1, new BigDecimal("100.00"), "Earn rewards");
        
        // Get current points
        BigDecimal pointsBefore = getRewardPoints(1);
        System.out.println("Points before redemption: " + pointsBefore);
        
        // Redeem 50 points ($0.50)
        TransactionResult result = manager.redeemRewards(
            1,                                  // cardId
            new BigDecimal("50.00"),            // pointsToRedeem
            "Cashback"                          // redeemType
        );
        
        Assert.assertTrue("Redemption should succeed", result.success);
        
        // Verify points deducted
        BigDecimal pointsAfter = getRewardPoints(1);
        Assert.assertEquals("Points should be reduced by 50", 
            new BigDecimal("50.00"), pointsAfter);
        
        System.out.println("✓ Rewards redeemed successfully");
    }
    
    // ============================================
    // TEST 8: INSUFFICIENT REWARDS (Should Fail)
    // ============================================
    @Test
    public void testRedeemRewards_InsufficientPoints_Fails() throws SQLException {
        System.out.println("\n[TEST 8] Insufficient Rewards");
        
        // Try to redeem without earning first
        TransactionResult result = manager.redeemRewards(
            1,
            new BigDecimal("100.00"),  // Not earned
            "Cashback"
        );
        
        Assert.assertFalse("Should fail with insufficient points", result.success);
        Assert.assertTrue("Error should mention points", 
            result.message.toLowerCase().contains("point"));
        
        System.out.println("✓ Insufficient rewards check working");
    }
    
    // ============================================
    // HELPER METHODS (Test utilities)
    // ============================================
    
    private void insertTestUser(int userId, String name, String email) throws SQLException {
        String sql = "INSERT INTO users (user_id, first_name, last_name, email, phone, date_of_birth, " +
                     "address, city, state, zip_code, country) VALUES " +
                     "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            pstmt.setString(2, name.split(" ")[0]);
            pstmt.setString(3, name.split(" ")[1]);
            pstmt.setString(4, email);
            pstmt.setString(5, "9876543210");
            pstmt.setDate(6, Date.valueOf("1995-01-01"));
            pstmt.setString(7, "123 Main St");
            pstmt.setString(8, "Bangalore");
            pstmt.setString(9, "KA");
            pstmt.setString(10, "560001");
            pstmt.setString(11, "India");
            pstmt.executeUpdate();
        }
    }
    
    private void insertTestCard(int cardId, int userId, String cardNumber, BigDecimal creditLimit) 
            throws SQLException {
        String sql = "INSERT INTO credit_cards (card_id, user_id, card_number, card_holder_name, " +
                     "card_type, expiry_month, expiry_year, cvv, credit_limit, current_balance, " +
                     "available_credit, status, issued_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            pstmt.setInt(2, userId);
            pstmt.setString(3, cardNumber);
            pstmt.setString(4, "John Doe");
            pstmt.setString(5, "Visa");
            pstmt.setInt(6, 12);
            pstmt.setInt(7, 2025);
            pstmt.setString(8, "123");
            pstmt.setBigDecimal(9, creditLimit);
            pstmt.setBigDecimal(10, BigDecimal.ZERO);
            pstmt.setBigDecimal(11, creditLimit);
            pstmt.setString(12, "Active");
            pstmt.setDate(13, Date.valueOf("2024-01-01"));
            pstmt.executeUpdate();
        }
    }
    
    private void insertTestMerchant(int merchantId, String name, int categoryId) throws SQLException {
        String sql = "INSERT INTO merchants (merchant_id, merchant_name, merchant_code, category_id, " +
                     "city, country, contact_email) VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, merchantId);
            pstmt.setString(2, name);
            pstmt.setString(3, "MERCH001");
            pstmt.setInt(4, categoryId);
            pstmt.setString(5, "Bangalore");
            pstmt.setString(6, "India");
            pstmt.setString(7, "merchant@example.com");
            pstmt.executeUpdate();
        }
    }
    
    private void insertTestCategory(int categoryId, String name, BigDecimal multiplier) throws SQLException {
        String sql = "INSERT INTO categories (category_id, category_name, rewards_multiplier) " +
                     "VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE rewards_multiplier = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, categoryId);
            pstmt.setString(2, name);
            pstmt.setBigDecimal(3, multiplier);
            pstmt.setBigDecimal(4, multiplier);
            pstmt.executeUpdate();
        }
    }
    
    private int insertTestBillingCycle(int cardId, BigDecimal totalCharges) throws SQLException {
        String sql = "INSERT INTO billing_cycles (card_id, cycle_start_date, cycle_end_date, " +
                     "statement_date, due_date, total_purchases, minimum_payment, total_balance, status) " +
                     "VALUES (?, CURDATE(), DATE_ADD(CURDATE(), INTERVAL 30 DAY), " +
                     "DATE_ADD(CURDATE(), INTERVAL 5 DAY), DATE_ADD(CURDATE(), INTERVAL 35 DAY), " +
                     "?, ?, ?, 'Open')";
        try (PreparedStatement pstmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            pstmt.setBigDecimal(1, new BigDecimal(cardId));
            pstmt.setBigDecimal(2, totalCharges);
            pstmt.setBigDecimal(3, totalCharges.multiply(new BigDecimal("0.10")));  // 10% minimum
            pstmt.setBigDecimal(4, totalCharges);
            pstmt.executeUpdate();
            
            try (ResultSet rs = pstmt.getGeneratedKeys()) {
                if (rs.next()) return rs.getInt(1);
            }
        }
        return -1;
    }
    
    private BigDecimal getCardBalance(int cardId) throws SQLException {
        String sql = "SELECT current_balance FROM credit_cards WHERE card_id = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) return rs.getBigDecimal("current_balance");
            }
        }
        return BigDecimal.ZERO;
    }
    
    private BigDecimal getRewardPoints(int cardId) throws SQLException {
        String sql = "SELECT COALESCE(SUM(current_balance), 0) as total FROM rewards_points " +
                     "WHERE card_id = ? AND expiry_date > NOW()";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setInt(1, cardId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) return rs.getBigDecimal("total");
            }
        }
        return BigDecimal.ZERO;
    }
    
    // ============================================
    // INNER CLASS: TransactionResult (Mock)
    // ============================================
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
