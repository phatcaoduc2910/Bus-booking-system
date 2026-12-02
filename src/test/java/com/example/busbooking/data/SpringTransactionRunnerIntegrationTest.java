package com.example.busbooking.data;

import com.example.busbooking.business.port.TransactionRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class SpringTransactionRunnerIntegrationTest {
    @Autowired TransactionRunner transactions;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;

    private final String fixturePrefix = "txrunner_" + UUID.randomUUID().toString().replace("-", "") + "_";

    @AfterEach
    void cleanFixtures() {
        jdbc.update("DELETE FROM locations WHERE starts_with(name, ?)", fixturePrefix);
    }

    @Test
    void requiredCreatesTransactionAndCommitsResult() {
        Long result = transactions.inTransaction(() -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isFalse();
            return insert("required");
        });

        assertThat(result).isNotNull();
        assertThat(count("required")).isEqualTo(1);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void requiredJoinsExternalTransactionAndRollsBackWithIt() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long outerTransactionId = transactionId();
            transactions.inTransaction(() -> {
                assertThat(transactionId()).isEqualTo(outerTransactionId);
                return insert("joined");
            });
            assertThat(count("joined")).isEqualTo(1);
            status.setRollbackOnly();
        });

        assertThat(count("joined")).isZero();
    }

    @Test
    void requiredRollsBackWritesAndPropagatesCallbackFailure() {
        RuntimeException failure = new IllegalStateException("Transaction test failure");

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            insert("failed");
            throw failure;
        })).isSameAs(failure);

        assertThat(count("failed")).isZero();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void readOnlyCreatesReadOnlyTransactionInPostgres() {
        String mode = transactions.inReadOnlyTransaction(() -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            return jdbc.queryForObject("SHOW transaction_read_only", String.class);
        });

        assertThat(mode).isEqualTo("on");
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void readOnlyRejectsDatabaseWrites() {
        assertThatThrownBy(() -> transactions.inReadOnlyTransaction(() -> insert("read-only")))
                .isInstanceOf(DataAccessException.class);

        assertThat(count("read-only")).isZero();
    }

    @Test
    void readOnlyJoinsExternalWritableTransactionWithoutChangingItsMode() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long outerTransactionId = transactionId();
            transactions.inReadOnlyTransaction(() -> {
                assertThat(transactionId()).isEqualTo(outerTransactionId);
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isFalse();
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("off");
                return null;
            });
        });
    }

    @Test
    void requiresNewCommitsIndependentlyAndRestoresOuterTransaction() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long outerTransactionId = transactionId();
            insert("outer-rollback");

            transactions.inNewTransaction(() -> {
                assertThat(transactionId()).isNotEqualTo(outerTransactionId);
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isFalse();
                return insert("inner-commit");
            });

            assertThat(transactionId()).isEqualTo(outerTransactionId);
            assertThat(count("inner-commit")).isEqualTo(1);
            status.setRollbackOnly();
        });

        assertThat(count("outer-rollback")).isZero();
        assertThat(count("inner-commit")).isEqualTo(1);
    }

    @Test
    void requiresNewFailureRollsBackOnlyInnerTransaction() {
        RuntimeException failure = new IllegalStateException("Independent transaction failure");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long outerTransactionId = transactionId();

            assertThatThrownBy(() -> transactions.inNewTransaction(() -> {
                insert("inner-rollback");
                throw failure;
            })).isSameAs(failure);

            assertThat(transactionId()).isEqualTo(outerTransactionId);
            insert("outer-commit");
        });

        assertThat(count("inner-rollback")).isZero();
        assertThat(count("outer-commit")).isEqualTo(1);
    }

    private Long transactionId() {
        return jdbc.queryForObject("SELECT txid_current()", Long.class);
    }

    private Long insert(String purpose) {
        return jdbc.queryForObject("""
                INSERT INTO locations (name, province, address)
                VALUES (?, 'Transaction test', 'Transaction test address') RETURNING id
                """, Long.class, fixturePrefix + purpose);
    }

    private int count(String purpose) {
        return jdbc.queryForObject("SELECT count(*) FROM locations WHERE name = ?",
                Integer.class, fixturePrefix + purpose);
    }
}
