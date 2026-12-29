package dev.joaopdias.auronix.integration;

import dev.joaopdias.auronix.core.fraud.dto.FraudTransferRequestResponseDto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import dev.joaopdias.auronix.core.account.AccountRepository;
import dev.joaopdias.auronix.core.account.entities.Account;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;
import dev.joaopdias.auronix.core.user.UserRepository;
import dev.joaopdias.auronix.core.user.entities.User;
import dev.joaopdias.auronix.core.fraud.FraudModelRegistry;
import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestRepository;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestService;
import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;
import dev.joaopdias.auronix.core.fraud.model.FraudFeatureSchema;
import tools.jackson.databind.ObjectMapper;
import dev.joaopdias.auronix.shared.messaging.ProcessedEventRepository;
import dev.joaopdias.auronix.shared.outbox.OutboxEventRepository;
import dev.joaopdias.auronix.shared.outbox.OutboxService;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class FinancePostgresIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
        .withDatabaseName("auronix")
        .withUsername("auronix")
        .withPassword("auronix");

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProcessedEventRepository processedEventRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private FraudModelRegistry fraudModelRegistry;

    @Autowired
    private FraudTransferRequestRepository fraudTransferRequestRepository;

    @Autowired
    private FraudTransferRequestService fraudTransferRequestService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    }

    @BeforeEach
    void setUp() {
        transactionTemplate = new TransactionTemplate(transactionManager);
        outboxEventRepository.deleteAll();
        processedEventRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM webauthn_authorization_audit");
        jdbcTemplate.update("DELETE FROM webauthn_challenges");
        jdbcTemplate.update("DELETE FROM webauthn_credentials");
        fraudTransferRequestRepository.deleteAll();
        accountRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void freshPostgresDatabaseUsesSingleCompleteInitialMigration() {
        assertThat(jdbcTemplate.queryForList(
            "SELECT version FROM flyway_schema_history WHERE type = 'SQL' ORDER BY installed_rank",
            String.class
        )).containsExactly("1", "2");
        assertThat(jdbcTemplate.queryForObject(
            "SELECT to_regclass('public.fraud_active_model') IS NOT NULL",
            Boolean.class
        )).isTrue();
        assertThat(jdbcTemplate.queryForObject(
            "SELECT count(*) FROM pg_constraint WHERE conrelid = 'public.fraud_transfer_requests'::regclass AND contype = 'f'",
            Integer.class
        )).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
            "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name IN " +
                "('webauthn_credentials', 'webauthn_challenges', 'webauthn_authorization_audit')",
            Integer.class
        )).isEqualTo(3);
    }

    @Test
    void databaseRejectsNegativeAccountBalance() {
        User user = user("negative-balance@example.com");
        Account account = new Account();
        account.setUser(user);
        account.setBalance(-1);

        assertThatThrownBy(() -> accountRepository.saveAndFlush(account))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateEventInsertIsAtomicUnderConcurrency() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executorService = Executors.newFixedThreadPool(2);

        Callable<Integer> insert = () -> {
            ready.countDown();
            start.await();
            return transactionTemplate.execute(status -> processedEventRepository.insertIfAbsent(
                UUID.randomUUID(),
                eventId,
                "transfer.create",
                aggregateId
            ));
        };

        try {
            List<Future<Integer>> futures = List.of(executorService.submit(insert), executorService.submit(insert));
            ready.await();
            start.countDown();

            int inserted = futures.getFirst().get() + futures.getLast().get();

            assertThat(inserted).isEqualTo(1);
            assertThat(processedEventRepository.count()).isEqualTo(1);
        } finally {
            executorService.shutdownNow();
        }
    }

    @Test
    void outboxEntryRollsBackWithBusinessTransaction() {
        User user = user("outbox-rollback@example.com");

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            Account account = new Account();
            account.setUser(user);
            account.setBalance(500);
            accountRepository.save(account);
            outboxService.enqueue(
                UUID.randomUUID(),
                "transfer.create",
                account.getId(),
                "transactions.exchange",
                "transaction.transfer.create",
                new CreateTransferEvent(user.getId(), account.getId(), 100)
            );
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(outboxEventRepository.count()).isZero();
        assertThat(accountRepository.count()).isZero();
    }

    @Test
    void candidatePublicationAndPromotionKeepOneAuditedActiveVersion() {
        jdbcTemplate.update("DELETE FROM fraud_model_promotion_audit");
        jdbcTemplate.update("DELETE FROM fraud_model_versions");
        insertModel("parity-v1");
        insertModel("parity-v2");

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM fraud_model_versions WHERE active", Integer.class)).isZero();
        jdbcTemplate.execute("SELECT promote_fraud_model('parity-v1', 'integration-test', 'verified fixture')");
        fraudModelRegistry.refreshActiveModel();
        assertThat(fraudModelRegistry.requireActiveModel().modelVersion()).isEqualTo("parity-v1");

        jdbcTemplate.execute("SELECT promote_fraud_model('parity-v2', 'integration-test', 'second verified fixture')");
        fraudModelRegistry.refreshActiveModel();
        assertThat(fraudModelRegistry.requireActiveModel().modelVersion()).isEqualTo("parity-v2");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM fraud_model_versions WHERE active", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM fraud_model_promotion_audit", Integer.class)).isEqualTo(2);
    }

    @Test
    void transferReviewStateAndAuditFieldsArePersistedButNotReturnedToCustomer() {
        User user = user("review-state@example.com");
        Account payer = account(user, 5000);
        User payeeUser = user("review-payee@example.com");
        Account payee = account(payeeUser, 1000);

        FraudTransferRequest request = new FraudTransferRequest();
        request.setId(UUID.randomUUID());
        request.setPayerUser(user);
        request.setPayerAccount(payer);
        request.setPayeeAccount(payee);
        request.setAmount(300);
        request.setStatus(FraudTransferStatus.UNDER_REVIEW);
        request.setModelVersion("parity-v1");
        request.setFraudScore(0.73);
        request.setReviewThreshold(0.6);
        request.setReasonCodes("[\"REVIEW_THRESHOLD_EXCEEDED\"]");
        fraudTransferRequestRepository.saveAndFlush(request);

        FraudTransferRequestResponseDto response = fraudTransferRequestService.findByPayer(request.getId(), user.getId());
        assertThat(response.status()).isEqualTo(FraudTransferStatus.UNDER_REVIEW);
        assertThat(response.amount()).isEqualTo(300);
        assertThat(response.toString()).doesNotContain("0.73", "REVIEW_THRESHOLD_EXCEEDED", "parity-v1");
        assertThat(fraudTransferRequestRepository.findById(request.getId()).orElseThrow().getReasonCodes())
            .contains("REVIEW_THRESHOLD_EXCEEDED");
    }

    @Test
    void reviewRequestPageIsScopedToPayerAndStatus() {
        User firstPayer = user("review-list-first@example.com");
        User secondPayer = user("review-list-second@example.com");
        Account firstAccount = account(firstPayer, 5000);
        Account secondAccount = account(secondPayer, 5000);
        User recipient = user("review-list-recipient@example.com");
        Account recipientAccount = account(recipient, 500);

        FraudTransferRequest ownedReview = request(firstPayer, firstAccount, recipientAccount,
            FraudTransferStatus.UNDER_REVIEW, 200);
        request(secondPayer, secondAccount, recipientAccount, FraudTransferStatus.UNDER_REVIEW, 300);
        request(firstPayer, firstAccount, recipientAccount, FraudTransferStatus.COMPLETED, 400);

        Page<FraudTransferRequestResponseDto> result = fraudTransferRequestService.findUnderReviewByPayer(
            firstPayer.getId(), PageRequest.of(0, 1)
        );

        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent()).singleElement().satisfies(dto -> {
            assertThat(dto.id()).isEqualTo(ownedReview.getId());
            assertThat(dto.status()).isEqualTo(FraudTransferStatus.UNDER_REVIEW);
            assertThat(dto.amount()).isEqualTo(200);
            assertThat(dto.recipientEmail()).isEqualTo(recipient.getEmail());
        });
    }

    @Test
    void authorizedRequestCanEnterSettlementOnlyWithItsPersistedTransferFields() {
        User payer = user("authorized-settlement-payer@example.com");
        Account payerAccount = account(payer, 5000);
        Account payeeAccount = account(user("authorized-settlement-payee@example.com"), 500);
        FraudTransferRequest request = request(
            payer, payerAccount, payeeAccount, FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT, 700
        );

        assertThat(fraudTransferRequestService.lockApprovedRequestForSettlement(
            request.getId(), payer.getId(), payeeAccount.getId(), 700
        )).isTrue();
        assertThatThrownBy(() -> fraudTransferRequestService.lockApprovedRequestForSettlement(
            request.getId(), payer.getId(), payeeAccount.getId(), 701
        )).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> fraudTransferRequestService.lockApprovedRequestForSettlement(
            request.getId(), payer.getId(), UUID.randomUUID(), 700
        )).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void activeModelWithUnsupportedFeatureOrderIsRejected() {
        jdbcTemplate.update("DELETE FROM fraud_model_promotion_audit");
        jdbcTemplate.update("DELETE FROM fraud_model_versions");
        List<String> unsupportedFeatures = new java.util.ArrayList<>(FraudFeatureSchema.FEATURES);
        java.util.Collections.reverse(unsupportedFeatures);
        insertModel("unsupported-order", unsupportedFeatures);
        jdbcTemplate.execute("SELECT promote_fraud_model('unsupported-order', 'integration-test', 'verify rejection')");

        FraudModelRegistry isolatedRegistry = new FraudModelRegistry();
        org.springframework.test.util.ReflectionTestUtils.setField(isolatedRegistry, "jdbcTemplate", jdbcTemplate);
        org.springframework.test.util.ReflectionTestUtils.setField(isolatedRegistry, "objectMapper", objectMapper);
        isolatedRegistry.refreshActiveModel();

        assertThat(isolatedRegistry.activeModelOrNull()).isNull();
        assertThatThrownBy(isolatedRegistry::requireActiveModel)
            .isInstanceOf(dev.joaopdias.auronix.core.fraud.FraudModelUnavailableException.class);
    }

    private void insertModel(String version) {
        insertModel(version, FraudFeatureSchema.FEATURES);
    }

    private void insertModel(String version, List<String> featureOrder) {
        String featurePayload = String.join("\",\"", featureOrder);
        String artifact = """
            {"modelVersion":"%s","algorithm":"logistic-regression","featureSchemaVersion":1,
             "features":["%s"],
             "means":[1000,100,0,1,30,0,0,1],"scales":[500,100,2,4,60,1,3,2],
             "coefficients":[0.001,0.2,0.5,-0.1,0.02,0.4,0.1,0.3],"intercept":-1.5,"reviewThreshold":0.6}
            """.formatted(version, featurePayload);
        String features = "[\"" + featurePayload + "\"]";
        String checksum;
        try {
            checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(artifact.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
        jdbcTemplate.update(
            "INSERT INTO fraud_model_versions(model_version, algorithm, feature_schema_version, feature_names, artifact, artifact_payload, checksum, provenance) " +
                "VALUES (?, 'logistic-regression', 1, ?::jsonb, ?::jsonb, ?, ?, '{}'::jsonb)",
            version, features, artifact, artifact, checksum
        );
    }

    private Account account(User user, long balance) {
        Account account = new Account();
        account.setUser(user);
        account.setBalance(balance);
        return accountRepository.saveAndFlush(account);
    }

    private FraudTransferRequest request(
        User payer,
        Account payerAccount,
        Account payeeAccount,
        FraudTransferStatus status,
        long amount
    ) {
        FraudTransferRequest request = new FraudTransferRequest();
        request.setId(UUID.randomUUID());
        request.setPayerUser(payer);
        request.setPayerAccount(payerAccount);
        request.setPayeeAccount(payeeAccount);
        request.setAmount(amount);
        request.setStatus(status);
        return fraudTransferRequestRepository.saveAndFlush(request);
    }

    private User user(String email) {
        User user = new User();
        user.setEmail(email);
        user.setName(email);
        user.setPassword("hashed-password");
        return userRepository.saveAndFlush(user);
    }
}
