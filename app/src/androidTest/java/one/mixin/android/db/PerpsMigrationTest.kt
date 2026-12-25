package one.mixin.android.db

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import one.mixin.android.Constants
import one.mixin.android.db.datasource.execSQL
import one.mixin.android.db.datasource.query
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PerpsMigrationTest {
    @Suppress("DEPRECATION")
    val migrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            freshMigrationTestDatabase(Constants.DataBase.PERPS_DB_NAME),
            AndroidSQLiteDriver(),
            PerpsDatabase::class,
        )

    @get:Rule
    val migrationTestDatabaseRule = migrationTestHelper.withMigrationTestDatabaseCleanup(Constants.DataBase.PERPS_DB_NAME)

    @Test
    fun migrate_1_3() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 1).close()

        migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME,
            3,
            true,
            PerpsDatabase.MIGRATION_1_2,
            PerpsDatabase.MIGRATION_2_3,
        )
    }

    @Test
    fun migrate_2_3_preservesDataAndAddsPerpsColumns() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 2).apply {
            insertMarket()
            insertPositionV2()
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME,
            3,
            true,
            PerpsDatabase.MIGRATION_2_3,
        )

        migratedDb.query(
            "SELECT price_scale, category, tags FROM markets WHERE market_id = 'market-1'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(cursor.getColumnIndexOrThrow("price_scale")))
            assertEquals("major", cursor.getString(cursor.getColumnIndexOrThrow("category")))
            assertEquals("[\"hot\"]", cursor.getString(cursor.getColumnIndexOrThrow("tags")))
        }

        migratedDb.query(
            """
            SELECT take_profit_price, stop_loss_price, liquidation_price, market_id, margin
            FROM positions
            WHERE position_id = 'position-1'
            """.trimIndent(),
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("take_profit_price")))
            assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("stop_loss_price")))
            assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("liquidation_price")))
            assertEquals("market-1", cursor.getString(cursor.getColumnIndexOrThrow("market_id")))
            assertEquals("100", cursor.getString(cursor.getColumnIndexOrThrow("margin")))
        }
    }

    @Test
    fun migrate_3_4_replacesPositionHistoriesWithOrders() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 3).apply {
            insertPositionHistoryV3()
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME,
            4,
            true,
            PerpsDatabase.MIGRATION_3_4,
        )

        migratedDb.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'position_histories'",
        ).use { cursor ->
            assertEquals(0, cursor.count)
        }

        migratedDb.execSQL(
            """
            INSERT INTO perps_orders (
                order_id, position_id, market_id, side, order_type, status, leverage, quantity,
                entry_price, close_price, realized_pnl, roe, close_reason, trigger_price,
                created_at, updated_at
            ) VALUES (
                'order-1', 'position-1', 'market-1', 'long', 'close', 'filled', 10, '1',
                '99000', '100000', '1000', '0.1', 'take_profit', NULL,
                '2026-05-15T15:00:00Z', '2026-05-15T15:00:00Z'
            )
            """.trimIndent(),
        )

        migratedDb.query(
            "SELECT leverage, close_price, realized_pnl, roe, close_reason FROM perps_orders WHERE order_id = 'order-1'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(10, cursor.getInt(cursor.getColumnIndexOrThrow("leverage")))
            assertEquals("100000", cursor.getString(cursor.getColumnIndexOrThrow("close_price")))
            assertEquals("1000", cursor.getString(cursor.getColumnIndexOrThrow("realized_pnl")))
            assertEquals("0.1", cursor.getString(cursor.getColumnIndexOrThrow("roe")))
            assertEquals("take_profit", cursor.getString(cursor.getColumnIndexOrThrow("close_reason")))
        }
    }

    @Test
    fun migrate_4_5_clearsOrders() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 4).apply {
            insertOrderV4()
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME,
            5,
            true,
            PerpsDatabase.MIGRATION_4_5,
        )

        migratedDb.query("SELECT COUNT(*) FROM perps_orders").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migrate_5_6_addsNullableDescriptions() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 5).close()

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME,
            6,
            true,
            PerpsDatabase.MIGRATION_5_6,
        )

        migratedDb.query("PRAGMA table_info(markets)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val notNullIndex = cursor.getColumnIndexOrThrow("notnull")
            var foundDescriptions = false
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == "descriptions") {
                    foundDescriptions = true
                    assertEquals(0, cursor.getInt(notNullIndex))
                }
            }
            assertTrue(foundDescriptions)
        }
    }

    @Test
    fun migrate_6_7_preservesMarkets() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 6).apply {
            insertMarket()
            close()
        }

        val migratedDb =
            migrationTestHelper.runMigrationsAndValidate(
                Constants.DataBase.PERPS_DB_NAME,
                7,
                true,
                PerpsDatabase.MIGRATION_6_7,
            )

        migratedDb.query("SELECT market_id FROM markets").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("market-1", cursor.getString(0))
        }

    }

    @Test
    fun migrate_7_8_clearsOrdersAndAddsFeeAndMarketMetrics() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 7).apply {
            insertMarket()
            insertOrderV7()
            close()
        }

        val migratedDb = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME,
            8,
            true,
            PerpsDatabase.MIGRATION_7_8,
        )

        migratedDb.query("SELECT market_id FROM markets").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("market-1", cursor.getString(0))
        }

        migratedDb.query("SELECT COUNT(*) FROM perps_orders").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        assertColumn(migratedDb, "perps_orders", "fee_amount", "'0'")
        assertColumn(migratedDb, "markets", "funding_interval_hours", "0")
        assertColumn(migratedDb, "markets", "next_funding_at", "''")
        assertColumn(migratedDb, "markets", "open_interest", "'0'")
    }

    @Test
    fun migrate_10_11_rebuildsOrdersAndPreservesPositionsAndMarkets() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 10).apply {
            insertMarket()
            insertPositionV2()
            insertOrderV7()
            close()
        }
        val db = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME, 11, true, PerpsDatabase.MIGRATION_10_11,
        )
        db.query("SELECT COUNT(*) FROM perps_orders").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        for (table in listOf("positions", "markets")) {
            db.query("SELECT COUNT(*) FROM $table").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        }
        db.query("PRAGMA table_info(perps_orders)").use { cursor ->
            val names = mutableListOf<String>()
            while (cursor.moveToNext()) names += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            assertTrue("margin_amount" in names)
            assertTrue("pay_amount" in names)
        }
    }

    @Test
    fun migrate_11_12_preservesPositionsAndAddsNullableFunding() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 11).apply {
            insertPositionV2()
            close()
        }
        val db = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME, 12, true, PerpsDatabase.MIGRATION_11_12,
        )
        db.query("SELECT margin, funding_amount FROM positions WHERE position_id = 'position-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("100", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
    }

    @Test
    fun migrate_12_13_addsUnknownMarketFeeRate() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 12).apply {
            insertMarket()
            close()
        }
        val db = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME, 13, true, PerpsDatabase.MIGRATION_12_13,
        )
        assertColumn(db, "markets", "fee_rate", "''")
        db.query("SELECT fee_rate FROM markets WHERE market_id = 'market-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("", cursor.getString(0))
        }
    }

    @Test
    fun migrate_13_14_preservesPositionsAndAddsMarginReductionLimit() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 13).apply {
            insertPositionV2()
            close()
        }
        val db = migrationTestHelper.runMigrationsAndValidate(
            Constants.DataBase.PERPS_DB_NAME, 14, true, PerpsDatabase.MIGRATION_13_14,
        )
        db.query("SELECT margin, leader_position_id, max_decrease_margin FROM positions WHERE position_id = 'position-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("100", cursor.getString(0))
            assertEquals("", cursor.getString(1))
            assertEquals("", cursor.getString(2))
        }
    }

    private fun assertColumn(
        db: SQLiteConnection,
        table: String,
        column: String,
        defaultValue: String,
    ) {
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val notNullIndex = cursor.getColumnIndexOrThrow("notnull")
            val defaultValueIndex = cursor.getColumnIndexOrThrow("dflt_value")
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == column) {
                    found = true
                    assertEquals(1, cursor.getInt(notNullIndex))
                    assertEquals(defaultValue, cursor.getString(defaultValueIndex))
                }
            }
            assertTrue(found)
        }
    }

    @Test
    fun migrate_8_9_addsTradeVolumeScore() {
        migrationTestHelper.createDatabase(Constants.DataBase.PERPS_DB_NAME, 8).apply {
            insertMarket()
            close()
        }

        val migratedDb =
            migrationTestHelper.runMigrationsAndValidate(
                Constants.DataBase.PERPS_DB_NAME,
                9,
                true,
                PerpsDatabase.MIGRATION_8_9,
            )

        migratedDb.query(
            "SELECT trade_volume_score_1d FROM markets WHERE market_id = 'market-1'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    private fun SQLiteConnection.insertMarket() {
        execSQL(
            """
            INSERT INTO markets (
                market_id, display_symbol, token_symbol, quote_symbol, mark_price, leverage,
                icon_url, category, tags, funding_rate, min_amount, max_amount, last, volume,
                high, low, open, change, bid_price, ask_price, created_at, updated_at
            ) VALUES (
                'market-1', 'BTC/USDT', 'BTC', 'USDT', '100000', 50,
                'https://example.com/btc.png', 'major', '["hot"]', '0.001', '0.001', '10',
                '99999', '12345', '101000', '98000', '99000', '0.02', '99998', '100001',
                '2026-05-15T15:00:00Z', '2026-05-15T15:00:00Z'
            )
            """.trimIndent(),
        )
    }

    private fun SQLiteConnection.insertPositionV2() {
        execSQL(
            """
            INSERT INTO positions (
                position_id, market_id, side, quantity, entry_price, margin, leverage, state,
                mark_price, unrealized_pnl, roe, settle_asset_id, open_pay_amount,
                open_pay_asset_id, bot_id, wallet_id, created_at, updated_at
            ) VALUES (
                'position-1', 'market-1', 'long', '1', '99000', '100', 20, 'open',
                '100000', '10', '0.1', 'asset-1', '100', 'asset-1', 'bot-1', 'wallet-1',
                '2026-05-15T15:00:00Z', '2026-05-15T15:00:00Z'
            )
            """.trimIndent(),
        )
    }

    private fun SQLiteConnection.insertPositionHistoryV3() {
        execSQL(
            """
            INSERT INTO position_histories (
                history_id, position_id, market_id, side, quantity, entry_price, close_price,
                realized_pnl, leverage, margin_method, open_at, closed_at
            ) VALUES (
                'history-1', 'position-1', 'market-1', 'long', '1', '99000', '100000',
                '1000', 20, 'cross', '2026-05-15T15:00:00Z', '2026-05-15T16:00:00Z'
            )
            """.trimIndent(),
        )
    }

    private fun SQLiteConnection.insertOrderV4() {
        execSQL(
            """
            INSERT INTO perps_orders (
                order_id, position_id, market_id, side, order_type, status, leverage, quantity,
                entry_price, close_price, realized_pnl, roe, close_reason, trigger_price,
                created_at, updated_at
            ) VALUES (
                'order-1', 'position-1', 'market-1', 'long', 'open', 'filled', 10, '1',
                '99000', '0', '0', '0', NULL, NULL,
                '2026-05-15T15:00:00Z', '2026-05-15T15:00:00Z'
            )
            """.trimIndent(),
        )
    }

    private fun SQLiteConnection.insertOrderV7() {
        execSQL(
            """
            INSERT INTO perps_orders (
                order_id, position_id, market_id, side, order_type, status, leverage, quantity,
                pay_amount, entry_price, close_price, realized_pnl, roe, close_reason, trigger_price,
                created_at, updated_at
            ) VALUES (
                'order-1', 'position-1', 'market-1', 'long', 'open', 'filled', 10, '1',
                '100', '99000', '0', '0', '0', NULL, NULL,
                '2026-05-15T15:00:00Z', '2026-05-15T15:00:00Z'
            )
            """.trimIndent(),
        )
    }
}
