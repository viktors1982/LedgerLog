package com.ledgerlog.finance.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * Verifies the KSP-exported Room SQLite schema (v1) executes cleanly inside real SQLite
 * with PRAGMA foreign_keys = ON, all 7 tables & unique indices intact, and FK cascades working.
 */
class LedgerLogDatabaseSchemaTest {

    @Test
    fun `exported Room schema v1 executes cleanly in SQLite with foreign keys and dedup uniqueness`() {
        val candidates = listOf(
            File("schemas/com.ledgerlog.finance.data.local.LedgerLogDatabase/1.json"),
            File("app/schemas/com.ledgerlog.finance.data.local.LedgerLogDatabase/1.json")
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertTrue("Room schema 1.json must be exported by KSP", schemaFile != null && schemaFile.exists())

        val root = JSONObject(schemaFile!!.readText())
        val dbObj = root.getJSONObject("database")
        assertEquals(1, dbObj.getInt("version"))
        val entities = dbObj.getJSONArray("entities")
        assertEquals(7, entities.length())

        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA foreign_keys = ON;")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val tableName = entity.getString("tableName")
                    val createSql = entity.getString("createSql").replace("\${TABLE_NAME}", tableName)
                    stmt.execute(createSql)
                    val indices = entity.optJSONArray("indices")
                    if (indices != null) {
                        for (j in 0 until indices.length()) {
                            stmt.execute(
                                indices.getJSONObject(j)
                                    .getString("createSql")
                                    .replace("\${TABLE_NAME}", tableName)
                            )
                        }
                    }
                }

                // Insert account + 2 transactions with identical SHA-256 dedupHash via INSERT OR IGNORE
                stmt.execute("INSERT INTO accounts(id, name, type, currency, initialBalanceMinor, iban, institution, includeInNetWorth, archived, createdAtMs) VALUES (1, 'Swedbank', 'CHECKING', 'EUR', 100000, 'LV80HABA', 'Swedbank', 1, 0, 1000);")
                stmt.execute("INSERT OR IGNORE INTO transactions(accountId, transferAccountId, transferToAmountMinor, categoryId, type, amountMinor, currency, dateIso, timestampMs, merchant, counterpartyIban, reference, notes, source, dedupHash) VALUES (1, NULL, NULL, 'groceries', 'EXPENSE', 1495, 'EUR', '2026-05-01', 1000, 'Rimi', '', 'ref1', '', 'IMPORT_CAMT053', 'sha256_unique_1');")
                stmt.execute("INSERT OR IGNORE INTO transactions(accountId, transferAccountId, transferToAmountMinor, categoryId, type, amountMinor, currency, dateIso, timestampMs, merchant, counterpartyIban, reference, notes, source, dedupHash) VALUES (1, NULL, NULL, 'groceries', 'EXPENSE', 1495, 'EUR', '2026-05-01', 1000, 'Rimi', '', 'ref1', '', 'IMPORT_CAMT053', 'sha256_unique_1');")
                // Multiple manual transactions with NULL dedupHash must succeed
                stmt.execute("INSERT INTO transactions(accountId, transferAccountId, transferToAmountMinor, categoryId, type, amountMinor, currency, dateIso, timestampMs, merchant, counterpartyIban, reference, notes, source, dedupHash) VALUES (1, NULL, NULL, 'dining', 'EXPENSE', 450, 'EUR', '2026-05-02', 2000, 'Coffee', '', '', '', 'MANUAL', NULL);")
                stmt.execute("INSERT INTO transactions(accountId, transferAccountId, transferToAmountMinor, categoryId, type, amountMinor, currency, dateIso, timestampMs, merchant, counterpartyIban, reference, notes, source, dedupHash) VALUES (1, NULL, NULL, 'dining', 'EXPENSE', 450, 'EUR', '2026-05-02', 2001, 'Coffee', '', '', '', 'MANUAL', NULL);")

                stmt.executeQuery("SELECT COUNT(*) FROM transactions;").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(3, rs.getInt(1)) // 1 deduplicated + 2 manual NULL-hash rows
                }

                // Verify investment_events SET NULL and transactions CASCADE when account is deleted
                stmt.execute("INSERT INTO investment_events(accountId, dateIso, timestampMs, eventType, ticker, quantityMicros, totalAmountMinor, feeMinor, currency, isInvestmentAccount, notes) VALUES (1, '2026-05-01', 1000, 'CONTRIBUTION', 'CASH', 0, 50000, 0, 'EUR', 1, '');")
                stmt.execute("DELETE FROM accounts WHERE id = 1;")

                stmt.executeQuery("SELECT COUNT(*) FROM transactions;").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
                stmt.executeQuery("SELECT accountId FROM investment_events;").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(null, rs.getObject(1))
                }
            }
        }
    }
}
