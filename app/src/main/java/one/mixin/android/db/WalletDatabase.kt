package one.mixin.android.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Database
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.ColumnTypeConverters
import androidx.room3.livedata.LiveDataDaoReturnTypeConverter
import androidx.room3.migration.Migration
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import androidx.sqlite.SQLiteConnection
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.api.response.web3.WalletOutput
import one.mixin.android.db.converter.AssetChangeListConverter
import one.mixin.android.db.converter.Web3TypeConverters
import one.mixin.android.db.datasource.RoomDatabaseCompat
import one.mixin.android.db.datasource.execSQL
import one.mixin.android.db.web3.AssetPriceHistoryDao
import one.mixin.android.db.web3.PrivacyBalanceHistoryDao
import one.mixin.android.db.web3.SafeWalletsDao
import one.mixin.android.db.web3.WalletOutputDao
import one.mixin.android.db.web3.Web3AddressDao
import one.mixin.android.db.web3.Web3ChainDao
import one.mixin.android.db.web3.Web3RawTransactionDao
import one.mixin.android.db.web3.Web3TokenDao
import one.mixin.android.db.web3.Web3TokensExtraDao
import one.mixin.android.db.web3.Web3TransactionDao
import one.mixin.android.db.web3.Web3WalletDao
import one.mixin.android.db.web3.vo.AssetPriceHistory
import one.mixin.android.db.web3.vo.AssetPriceSyncState
import one.mixin.android.db.web3.vo.PrivacyBalanceHourlyDelta
import one.mixin.android.db.web3.vo.PrivacyBalanceSyncState
import one.mixin.android.db.web3.vo.SafeWallets
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.db.web3.vo.Web3Chain
import one.mixin.android.db.web3.vo.Web3RawTransaction
import one.mixin.android.db.web3.vo.Web3Token
import one.mixin.android.db.web3.vo.Web3TokensExtra
import one.mixin.android.db.web3.vo.Web3Transaction
import one.mixin.android.db.web3.vo.Web3Wallet
import one.mixin.android.util.database.dbDir
import one.mixin.android.vo.Property
import one.mixin.android.vo.route.Order
import kotlinx.coroutines.asCoroutineDispatcher
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

@Database(
    entities = [
        Web3Token::class,
        Web3Transaction::class,
        Web3Wallet::class,
        Web3Address::class,
        Web3TokensExtra::class,
        Web3Chain::class,
        Web3RawTransaction::class,
        Property::class,
        Order::class,
        SafeWallets::class,
        WalletOutput::class,
        AssetPriceHistory::class,
        AssetPriceSyncState::class,
        PrivacyBalanceHourlyDelta::class,
        PrivacyBalanceSyncState::class,
    ],
    version = 9,
)
@ColumnTypeConverters(Web3TypeConverters::class, AssetChangeListConverter::class)
@DaoReturnTypeConverters(
    LiveDataDaoReturnTypeConverter::class,
    PagingSourceDaoReturnTypeConverter::class,
)
abstract class WalletDatabase : RoomDatabase() {
    companion object {
        private var INSTANCE: WalletDatabase? = null

        private val lock = Any()
        private var currentIdentityNumber: String? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("DROP TABLE IF EXISTS transactions")
                connection.execSQL("DELETE FROM properties") // delete old offset
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `transactions` (`transaction_hash` TEXT NOT NULL, `chain_id` TEXT NOT NULL, `address` TEXT NOT NULL, `transaction_type` TEXT NOT NULL, `status` TEXT NOT NULL, `block_number` INTEGER NOT NULL, `fee` TEXT NOT NULL, `senders` TEXT, `receivers` TEXT, `approvals` TEXT, `send_asset_id` TEXT, `receive_asset_id` TEXT, `transaction_at` TEXT NOT NULL, `created_at` TEXT NOT NULL, `updated_at` TEXT NOT NULL, PRIMARY KEY(`transaction_hash`, `chain_id`, `address`))
                    """
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_address_transaction_at` ON `transactions` (`address`, `transaction_at`)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_transaction_type_send_asset_id_receive_asset_id_transaction_at` ON `transactions` (`transaction_type`, `send_asset_id`, `receive_asset_id`, `transaction_at`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE tokens ADD COLUMN level INTEGER NOT NULL DEFAULT ${Constants.AssetLevel.VERIFIED}")
                connection.execSQL("ALTER TABLE transactions ADD COLUMN level INTEGER NOT NULL DEFAULT ${Constants.AssetLevel.UNKNOWN}")
                connection.execSQL("DELETE FROM properties WHERE `key` IN (SELECT DISTINCT destination FROM addresses)") // delete old offset
                connection.execSQL("DROP INDEX IF EXISTS `index_transactions_transaction_type_send_asset_id_receive_asset_id_transaction_at`")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_transaction_type_send_asset_id_receive_asset_id_transaction_at_level` ON `transactions` (`transaction_type`, `send_asset_id`, `receive_asset_id`, `transaction_at`, `level`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE addresses ADD COLUMN path TEXT")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS `orders` (`order_id` TEXT NOT NULL, `wallet_id` TEXT NOT NULL, `user_id` TEXT NOT NULL, `pay_asset_id` TEXT NOT NULL, `receive_asset_id` TEXT NOT NULL, `pay_amount` TEXT NOT NULL, `receive_amount` TEXT, `pay_trace_id` TEXT, `receive_trace_id` TEXT, `state` TEXT NOT NULL, `created_at` TEXT NOT NULL, `order_type` TEXT NOT NULL, `fund_status` TEXT, `price` TEXT, `pending_amount` TEXT, `filled_receive_amount` TEXT, `expected_receive_amount` TEXT, `expired_at` TEXT, PRIMARY KEY(`order_id`))")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_orders_state_created_at` ON `orders` (`state`, `created_at`)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_orders_order_type_created_at` ON `orders` (`order_type`, `created_at`)")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS `safe_wallets` (`wallet_id` TEXT NOT NULL, `name` TEXT NOT NULL, `created_at` TEXT NOT NULL, `updated_at` TEXT NOT NULL, `role` TEXT NOT NULL, `chain_id` TEXT NOT NULL, `address` TEXT NOT NULL, `url` TEXT NOT NULL, PRIMARY KEY(`wallet_id`))")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS `outputs` (`output_id` TEXT NOT NULL, `asset_id` TEXT NOT NULL, `transaction_hash` TEXT NOT NULL, `output_index` INTEGER NOT NULL, `amount` TEXT NOT NULL, `address` TEXT NOT NULL, `pubkey_hex` TEXT NOT NULL, `pubkey_type` TEXT NOT NULL, `status` TEXT NOT NULL, `created_at` TEXT NOT NULL, `updated_at` TEXT NOT NULL, PRIMARY KEY(`output_id`))")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE transactions ADD COLUMN sponsor_fee_asset_id TEXT")
                connection.execSQL("ALTER TABLE transactions ADD COLUMN sponsor_fee_amount TEXT")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS `asset_price_histories` (`asset_id` TEXT NOT NULL, `granularity` INTEGER NOT NULL, `bucket_at` INTEGER NOT NULL, `price_usd` TEXT NOT NULL, PRIMARY KEY(`asset_id`, `granularity`, `bucket_at`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `asset_price_sync_states` (`asset_id` TEXT NOT NULL, `hourly_synced_to` INTEGER NOT NULL, `hour6_synced_to` INTEGER NOT NULL, `daily_synced_to` INTEGER NOT NULL, `weekly_synced_to` INTEGER NOT NULL, PRIMARY KEY(`asset_id`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `privacy_balance_hourly_deltas` (`kernel_asset_id` TEXT NOT NULL, `bucket_hour` INTEGER NOT NULL, `delta_amount` TEXT NOT NULL, PRIMARY KEY(`kernel_asset_id`, `bucket_hour`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `privacy_balance_sync_states` (`user_id` TEXT NOT NULL, `last_sequence` INTEGER NOT NULL, `anchor_hour` INTEGER NOT NULL, `synced_to_hour` INTEGER NOT NULL, `last_pruned_at` INTEGER NOT NULL, `completed` INTEGER NOT NULL, PRIMARY KEY(`user_id`))")
            }
        }

        fun getDatabase(
            context: Context,
            identityNumber: String,
        ): WalletDatabase {
            val scopedIdentity = identityNumber.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("identityNumber is required for WalletDatabase")
            synchronized(lock) {
                if (INSTANCE != null && currentIdentityNumber != scopedIdentity) {
                    INSTANCE?.close()
                    INSTANCE = null
                }
                if (INSTANCE == null) {
                    val dir = dbDir(context, scopedIdentity)
                    val dbFile = File(dir, Constants.DataBase.WEB3_DB_NAME)
                    if (BuildConfig.DEBUG) {
                        resetDevV9PriceCacheIfNeeded(dbFile)
                    }
                    val builder =
                        Room.databaseBuilder(
                            context,
                            WalletDatabase::class.java,
                            dbFile.absolutePath,
                        ).setDriver(ReportingAndroidSQLiteDriver("Wallet", 9))
                            .addCallback(
                            object : Callback() {
                                override suspend fun onOpen(connection: SQLiteConnection) {
                                    super.onOpen(connection)
                                    connection.execSQL("PRAGMA synchronous = NORMAL")
                                }
                            },
                        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
                            .enableMultiInstanceInvalidation()
                            .setQueryCoroutineContext(
                                Executors.newFixedThreadPool(
                                    max(
                                        2,
                                        min(Runtime.getRuntime().availableProcessors() - 1, 4),
                                    ),
                                ).asCoroutineDispatcher(),
                            )
                    val database = builder.build()
                    INSTANCE = database
                    currentIdentityNumber = scopedIdentity
                }
            }
            return INSTANCE as WalletDatabase
        }

        // Recover dev installs from earlier v9 price-cache schemas without touching wallet data.
        private fun resetDevV9PriceCacheIfNeeded(dbFile: File) {
            if (!dbFile.exists()) return
            val db = try {
                SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            } catch (e: Exception) {
                Timber.w(e)
                return
            }
            try {
                if (db.version != 9) return
                val syncColumns = buildSet {
                    db.rawQuery("PRAGMA table_info(`asset_price_sync_states`)", null).use { cursor ->
                        val nameIndex = cursor.getColumnIndex("name")
                        while (cursor.moveToNext()) {
                            if (nameIndex >= 0) add(cursor.getString(nameIndex))
                        }
                    }
                }
                val privacyTables = buildSet {
                    db.rawQuery(
                        "SELECT name FROM sqlite_master WHERE type = 'table' AND name IN ('privacy_balance_hourly_deltas', 'privacy_balance_sync_states')",
                        null,
                    ).use { cursor ->
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }
                if ("hour6_synced_to" in syncColumns &&
                    "weekly_synced_to" in syncColumns &&
                    privacyTables.size == 2
                ) {
                    return
                }
                db.beginTransaction()
                try {
                    db.execSQL("DROP TABLE IF EXISTS `wallet_balance_histories`")
                    db.execSQL("DROP TABLE IF EXISTS `asset_price_histories`")
                    db.execSQL("DROP TABLE IF EXISTS `asset_price_sync_states`")
                    db.execSQL("DROP TABLE IF EXISTS `privacy_balance_hourly_deltas`")
                    db.execSQL("DROP TABLE IF EXISTS `privacy_balance_sync_states`")
                    db.version = 8
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } catch (e: Exception) {
                Timber.w(e)
            } finally {
                db.close()
            }
        }
    }

    abstract fun web3TokenDao(): Web3TokenDao
    abstract fun web3TransactionDao(): Web3TransactionDao
    abstract fun web3WalletDao(): Web3WalletDao
    abstract fun web3AddressDao(): Web3AddressDao
    abstract fun web3TokensExtraDao(): Web3TokensExtraDao
    abstract fun web3ChainDao(): Web3ChainDao
    abstract fun web3PropertyDao(): Web3PropertyDao
    abstract fun web3RawTransactionDao(): Web3RawTransactionDao

    abstract fun walletOutputDao(): WalletOutputDao
    abstract fun orderDao(): OrderDao
    abstract fun safeWalletsDao(): SafeWalletsDao
    abstract fun assetPriceHistoryDao(): AssetPriceHistoryDao
    abstract fun privacyBalanceHistoryDao(): PrivacyBalanceHistoryDao

    override fun close() {
        super.close()
        INSTANCE = null
        currentIdentityNumber = null
    }
}
