package one.mixin.android.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.db.datasource.RoomDatabaseCompat
import one.mixin.android.db.pending.PendingDatabaseImp
import one.mixin.android.vo.AssetPriceHistory
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_DAILY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOURLY
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_HOUR_6
import one.mixin.android.vo.AssetPriceHistory.Companion.GRANULARITY_WEEKLY
import one.mixin.android.vo.AssetPriceSyncState
import one.mixin.android.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.vo.PrivacyBalanceSyncState
import java.math.BigDecimal
import one.mixin.android.fts.FtsDatabase
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Room3DatabaseCompatibilityTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun mainDatabasePreservesLegacyRawTransaction() {
        verifyLegacyDatabase(
            MixinDatabase::class.java,
            "INSERT INTO raw_transactions(request_id, raw_transaction, receiver_id, type, state, created_at) VALUES('request', 'signed-main', 'receiver', 1, 'pending', '2026-09-08T00:00:00Z')",
            "SELECT request_id || ':' || raw_transaction FROM raw_transactions",
            "request:signed-main",
        )
    }

    @Test
    fun primitiveAssetMigrationPreservesExistingTokens() {
        verifyLegacyDatabase(
            MixinDatabase::class.java,
            "INSERT INTO tokens(asset_id, kernel_asset_id, symbol, name, icon_url, price_btc, price_usd, chain_id, change_usd, change_btc, confirmations, asset_key, dust, precision) VALUES('asset', 'kernel', 'BTC', 'Bitcoin', '', '1', '100', 'asset', '0', '0', 1, '', '0', 8)",
            "SELECT asset_id || ':' || COALESCE(primitive_asset_id, 'missing') FROM tokens",
            "asset:missing",
            schemaVersion = 72,
            migrations = arrayOf(
                MixinDatabaseMigrations.MIGRATION_72_73,
                MixinDatabaseMigrations.MIGRATION_73_74,
                MixinDatabaseMigrations.MIGRATION_74_75,
            ),
        )
    }

    @Test
    fun addressLastUsedMigrationPreservesExistingAddresses() {
        verifyLegacyDatabase(
            MixinDatabase::class.java,
            "INSERT INTO addresses(address_id, type, asset_id, chain_id, destination, label, updated_at, tag, dust) VALUES('address', 'address', 'asset', 'chain', 'dest', 'Label', '2026-01-01T00:00:00Z', NULL, NULL)",
            "SELECT address_id || ':' || COALESCE(last_used_at, 'missing') FROM addresses",
            "address:missing",
            schemaVersion = 73,
            migrations = arrayOf(
                MixinDatabaseMigrations.MIGRATION_73_74,
                MixinDatabaseMigrations.MIGRATION_74_75,
            ),
        )
    }

    @Test
    fun tokenLevelMigrationPreservesExistingTokens() {
        verifyLegacyDatabase(
            MixinDatabase::class.java,
            "INSERT INTO tokens(asset_id, kernel_asset_id, symbol, name, icon_url, price_btc, price_usd, chain_id, change_usd, change_btc, confirmations, asset_key, dust, precision) VALUES('asset', 'kernel', 'BTC', 'Bitcoin', '', '1', '100', 'asset', '0', '0', 1, '', '0', 8)",
            "SELECT asset_id || ':' || level FROM tokens",
            "asset:10",
            schemaVersion = 73,
            migrations = arrayOf(
                MixinDatabaseMigrations.MIGRATION_73_74,
                MixinDatabaseMigrations.MIGRATION_74_75,
            ),
        )
    }

    @Test
    fun mainDatabaseMigration73To75UpgradesSchemaAndCreatesBalanceHistoryTables() {
        verifyLegacyDatabase(
            MixinDatabase::class.java,
            "INSERT INTO tokens(asset_id, kernel_asset_id, symbol, name, icon_url, price_btc, price_usd, chain_id, change_usd, change_btc, confirmations, asset_key, dust, precision) VALUES('asset', 'kernel', 'BTC', 'Bitcoin', '', '1', '100', 'asset', '0', '0', 1, '', '0', 8)",
            "SELECT asset_id || ':' || level FROM tokens",
            "asset:10",
            schemaVersion = 73,
            migrations = arrayOf(
                MixinDatabaseMigrations.MIGRATION_73_74,
                MixinDatabaseMigrations.MIGRATION_74_75,
            ),
        ) { database ->
            assertScalar(
                database,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('asset_price_histories', 'privacy_balance_hourly_deltas')",
                "2",
            )
            assertScalar(
                database,
                "SELECT COUNT(*) FROM pragma_table_info('addresses') WHERE name = 'last_used_at'",
                "1",
            )
        }
    }

    @Test
    fun walletDatabasePreservesLegacyRawTransaction() {
        verifyLegacyDatabase(
            WalletDatabase::class.java,
            "INSERT INTO raw_transactions(hash, chain_id, account, nonce, raw, state, created_at, updated_at) VALUES('hash', 'chain', 'account', '7', 'signed-wallet', 'pending', '2026-09-08T00:00:00Z', '2026-09-08T00:00:00Z')",
            "SELECT hash || ':' || raw || ':' || nonce FROM raw_transactions",
            "hash:signed-wallet:7",
        )
    }

    @Test
    fun mainDatabaseMigration74To75CreatesAssetPriceTables() {
        verifyLegacyDatabase(
            MixinDatabase::class.java,
            "INSERT INTO raw_transactions(request_id, raw_transaction, receiver_id, type, state, created_at) VALUES('request', 'signed-main', 'receiver', 1, 'pending', '2026-09-08T00:00:00Z')",
            "SELECT request_id || ':' || raw_transaction FROM raw_transactions",
            "request:signed-main",
            schemaVersion = 74,
            migrations = arrayOf(MixinDatabaseMigrations.MIGRATION_74_75),
        ) { database ->
            assertScalar(
                database,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('asset_price_histories', 'privacy_balance_hourly_deltas')",
                "2",
            )
            assertScalar(
                database,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('wallet_balance_histories', 'asset_price_sync_states', 'privacy_balance_sync_states')",
                "0",
            )
            runBlocking {
                val dao = database.assetPriceHistoryDao()
                val hourly = AssetPriceHistory("asset", GRANULARITY_HOURLY, 100L, "10")
                val hour6 = AssetPriceHistory("asset", GRANULARITY_HOUR_6, 100L, "10.5")
                val daily = AssetPriceHistory("asset", GRANULARITY_DAILY, 100L, "11")
                val weekly = AssetPriceHistory("asset", GRANULARITY_WEEKLY, 100L, "12")
                val state = AssetPriceSyncState("asset", 100L, 100L, 100L, 100L)
                dao.saveSyncResult(
                    assetId = "asset",
                    clearGranularities = setOf(GRANULARITY_HOURLY),
                    upsertItems = listOf(hourly),
                    insertIgnoreItems = listOf(hour6, daily, weekly),
                    syncState = state,
                )
                val laterHourly = hourly.copy(bucketAt = 200L, priceUsd = "13")
                val updated = state.copy(hourlySyncedTo = 200L)
                dao.saveSyncResult(
                    assetId = "asset",
                    insertIgnoreItems = listOf(laterHourly, daily.copy(priceUsd = "999")),
                    pruneCutoffs = mapOf(GRANULARITY_HOURLY to 200L),
                    syncState = updated,
                )
                assertEquals(listOf(laterHourly), dao.pricesSince(listOf("asset"), GRANULARITY_HOURLY, 0L))
                assertEquals(listOf(hour6), dao.pricesSince(listOf("asset"), GRANULARITY_HOUR_6, 0L))
                assertEquals(listOf(daily), dao.pricesSince(listOf("asset"), GRANULARITY_DAILY, 0L))
                assertEquals(listOf(weekly), dao.pricesSince(listOf("asset"), GRANULARITY_WEEKLY, 0L))
                assertEquals(listOf(updated), dao.syncStates(listOf("asset")))

                val historyDao = database.privacyBalanceHistoryDao()
                val historyState = PrivacyBalanceSyncState(
                    userId = "user-1",
                    lastSequence = 10L,
                    anchorHour = 1000L,
                    syncedToHour = 2000L,
                    lastPrunedAt = 2000L,
                    completed = true,
                )
                assertTrue(
                    historyDao.applyPageDeltas(
                        pageDeltas = mapOf(
                            ("k-btc" to 0L) to BigDecimal("1.5"),
                            ("k-btc" to 1000L) to BigDecimal("0.25"),
                            ("k-btc" to 2000L) to BigDecimal("-0.5"),
                        ),
                        expectedLastSequence = -1L,
                        state = historyState,
                    ),
                )
                assertEquals(historyState, historyDao.getSyncState("user-1"))
                assertEquals(3, historyDao.allDeltas().size)

                assertEquals(
                    one.mixin.android.vo.ReplaceAssetDeltasResult.UPDATED,
                    historyDao.replaceAssetDeltas(
                        kernelAssetId = "k-btc",
                        deltas = mapOf(
                            ("k-btc" to 0L) to BigDecimal("1.5"),
                            ("k-btc" to 1000L) to BigDecimal("0.25"),
                            ("k-btc" to 2000L) to BigDecimal("0.25"),
                        ),
                        syncedToHour = 2000L,
                        userId = "user-1",
                        expectedLastSequence = 10L,
                    ),
                )
                assertEquals("0.25", historyDao.allDeltas().single { it.bucketHour == 2000L }.deltaAmount)

                historyDao.foldBefore(cutoffHour = 1500L, userId = "user-1", prunedAt = 3000L)
                val afterFold = historyDao.allDeltas()
                assertEquals(2, afterFold.size)
                assertEquals(PrivacyBalanceHourlyDelta("k-btc", 0L, "1.75"), afterFold.single { it.bucketHour == 0L })
                assertEquals(3000L, historyDao.getSyncState("user-1")?.lastPrunedAt)

                historyDao.clearAll()
                assertTrue(historyDao.allDeltas().isEmpty())
                assertEquals(null, historyDao.getSyncState("user-1"))
            }
        }
    }

    @Test
    fun perpsDatabasePreservesLegacyFavorite() {
        verifyLegacyDatabase(
            PerpsDatabase::class.java,
            "INSERT INTO favorites(market_id, is_favored, created_at) VALUES('market', 1, '2026-09-08T00:00:00Z')",
            "SELECT market_id || ':' || is_favored FROM favorites",
            "market:1",
        )
    }

    @Test
    fun perpsOrderMigrationClearsLegacyOrdersForResync() {
        verifyLegacyDatabase(
            PerpsDatabase::class.java,
            """
                INSERT INTO perps_orders (
                    order_id, position_id, market_id, side, order_type, status, leverage,
                    quantity, pay_amount, fee_amount, entry_price, close_price, realized_pnl,
                    roe, created_at, updated_at
                ) VALUES (
                    'order', 'position', 'market', 'long', 'close', 'filled', 10,
                    '1', '10', '2', '100', '110', '10', '0.1',
                    '2026-09-28T00:00:00Z', '2026-09-28T00:00:00Z'
                )
            """.trimIndent(),
            "SELECT COUNT(*) FROM perps_orders",
            "0",
            schemaVersion = 9,
            migrations = arrayOf(PerpsDatabase.MIGRATION_9_10, PerpsDatabase.MIGRATION_10_11, PerpsDatabase.MIGRATION_11_12, PerpsDatabase.MIGRATION_12_13),
        )
    }

    @Test
    fun perpsCloseFeeMigrationPreservesPositionsWithUnknownFee() {
        verifyLegacyDatabase(
            PerpsDatabase::class.java,
            """
                INSERT INTO positions (
                    position_id, market_id, side, quantity, entry_price, margin, leverage, state,
                    mark_price, unrealized_pnl, roe, settle_asset_id, open_pay_amount, open_pay_asset_id,
                    bot_id, wallet_id, created_at, updated_at
                ) VALUES (
                    'position', 'market', 'long', '1', '100', '10', 10, 'open',
                    '102', '2', '0.2', 'asset', '10', 'asset', 'bot', 'wallet',
                    '2026-10-09T00:00:00Z', '2026-10-09T00:00:00Z'
                )
            """.trimIndent(),
            "SELECT margin || ':' || unrealized_pnl || ':' || estimated_close_fee FROM positions",
            "10:2:",
            schemaVersion = 10,
            migrations = arrayOf(PerpsDatabase.MIGRATION_10_11, PerpsDatabase.MIGRATION_11_12, PerpsDatabase.MIGRATION_12_13),
        )
    }

    @Test
    fun signalDatabasePreservesLegacyKeyBytes() {
        verifyLegacyDatabase(
            SignalDatabase::class.java,
            "INSERT INTO prekeys(prekey_id, record) VALUES(17, X'0001FF80')",
            "SELECT prekey_id || ':' || hex(record) FROM prekeys",
            "17:0001FF80",
        )
    }

    @Test
    fun pendingDatabasePreservesLegacyMessage() {
        verifyLegacyDatabase(
            PendingDatabaseImp::class.java,
            "INSERT INTO flood_messages(message_id, data, created_at) VALUES('message', 'pending-payload', '2026-09-08T00:00:00Z')",
            "SELECT message_id || ':' || data FROM flood_messages",
            "message:pending-payload",
            schemaName = "one.mixin.android.db.pending.PendingDataBaseImp",
        )
    }

    @Test
    fun ftsDatabasePreservesLegacySearchIndex() {
        verifyLegacyDatabase(
            FtsDatabase::class.java,
            "INSERT INTO messages_fts(content) VALUES('retained searchable content')",
            "SELECT content FROM messages_fts WHERE content MATCH 'searchable'",
            "retained searchable content",
        )
    }

    private fun <T : RoomDatabase> verifyLegacyDatabase(
        databaseClass: Class<T>,
        insertSql: String,
        selectSql: String,
        expectedValue: String,
        schemaName: String = databaseClass.name,
        schemaVersion: Int? = null,
        migrations: Array<Migration> = emptyArray(),
        verify: (T) -> Unit = {},
    ) {
        val schemaDirectory = listOf(File("schemas/googlePlay/$schemaName"), File("app/schemas/googlePlay/$schemaName"))
            .firstOrNull(File::isDirectory)
        requireNotNull(schemaDirectory) { "Missing exported schema for $schemaName in ${File(".").absolutePath}" }
        val latestSchemaFile = requireNotNull(schemaDirectory.listFiles()?.filter { it.extension == "json" }?.maxByOrNull { it.nameWithoutExtension.toInt() })
        val latestSchema = JsonParser.parseString(latestSchemaFile.readText()).asJsonObject.getAsJsonObject("database")
        val schemaFile = schemaVersion?.let { File(schemaDirectory, "$it.json") } ?: latestSchemaFile
        val schema = JsonParser.parseString(schemaFile.readText()).asJsonObject.getAsJsonObject("database")
        val version = schema.get("version").asInt
        val targetVersion = latestSchema.get("version").asInt
        val identityHash = latestSchema.get("identityHash").asString
        val file = File(temporaryFolder.root, "${databaseClass.simpleName}.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { legacy ->
            schema.getAsJsonArray("entities").forEach { entityElement ->
                val entity = entityElement.asJsonObject
                val tableName = entity.get("tableName").asString
                legacy.execSQL(entity.get("createSql").asString.replace("\${TABLE_NAME}", tableName))
                entity.getAsJsonArray("indices")?.forEach { index ->
                    legacy.execSQL(index.asJsonObject.get("createSql").asString.replace("\${TABLE_NAME}", tableName))
                }
                entity.getAsJsonArray("contentSyncTriggers")?.forEach { trigger -> legacy.execSQL(trigger.asString) }
            }
            schema.getAsJsonArray("views")?.forEach { viewElement ->
                val view = viewElement.asJsonObject
                legacy.execSQL(view.get("createSql").asString.replace("\${VIEW_NAME}", view.get("viewName").asString))
            }
            schema.getAsJsonArray("setupQueries").forEach { legacy.execSQL(it.asString) }
            legacy.version = version
            legacy.execSQL(insertSql)
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        repeat(2) {
            val database = Room.databaseBuilder(context, databaseClass, file.absolutePath)
                .setDriver(ReportingAndroidSQLiteDriver(databaseClass.simpleName, targetVersion))
                .addMigrations(*migrations)
                .allowMainThreadQueries()
                .build()
            try {
                assertScalar(database, selectSql, expectedValue)
                assertScalar(database, "SELECT identity_hash FROM room_master_table WHERE id = 42", identityHash)
                assertScalar(database, "PRAGMA user_version", targetVersion.toString())
                assertScalar(database, "PRAGMA integrity_check", "ok")
                RoomDatabaseCompat.query(database, "PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
                verify(database)
            } finally {
                database.close()
            }
        }
    }

    private fun assertScalar(database: RoomDatabase, sql: String, expected: String) {
        RoomDatabaseCompat.query(database, sql).use { cursor ->
            assertTrue(cursor.moveToFirst(), sql)
            assertEquals(expected, cursor.getString(0), sql)
            assertFalse(cursor.moveToNext(), sql)
        }
    }
}
