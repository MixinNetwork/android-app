package one.mixin.android.db

import android.content.Context
import androidx.room3.Database
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import androidx.sqlite.SQLiteConnection
import one.mixin.android.Constants
import one.mixin.android.api.response.perps.PerpsFavorite
import one.mixin.android.api.response.perps.PerpsMarket
import one.mixin.android.api.response.perps.PerpsMarketCategoryRelation
import one.mixin.android.api.response.perps.PerpsOrder
import one.mixin.android.api.response.perps.PerpsPosition
import one.mixin.android.db.datasource.execSQL
import one.mixin.android.db.perps.PerpsFavoriteDao
import one.mixin.android.db.perps.PerpsMarketDao
import one.mixin.android.db.perps.PerpsMarketCategoryDao
import one.mixin.android.db.perps.PerpsOrderDao
import one.mixin.android.db.perps.PerpsPositionDao
import one.mixin.android.util.database.dbDir
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

@Database(
    entities = [
        PerpsPosition::class,
        PerpsOrder::class,
        PerpsMarket::class,
        PerpsFavorite::class,
        PerpsMarketCategoryRelation::class,
    ],
    version = 14,
)
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
abstract class PerpsDatabase : RoomDatabase() {
    companion object {
        private var INSTANCE: PerpsDatabase? = null
        private val lock = Any()
        private var currentIdentityNumber: String? = null
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE markets ADD COLUMN category TEXT NOT NULL DEFAULT ''")
                    connection.execSQL("ALTER TABLE markets ADD COLUMN tags TEXT NOT NULL DEFAULT '[]'")
                }
            }
        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE positions ADD COLUMN take_profit_price TEXT")
                    connection.execSQL("ALTER TABLE positions ADD COLUMN stop_loss_price TEXT")
                    connection.execSQL("ALTER TABLE positions ADD COLUMN liquidation_price TEXT")
                    connection.execSQL("ALTER TABLE markets ADD COLUMN price_scale INTEGER NOT NULL DEFAULT 2")
                }
            }
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("DROP TABLE IF EXISTS position_histories")
                    connection.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS perps_orders (
                            order_id TEXT NOT NULL PRIMARY KEY,
                            position_id TEXT NOT NULL,
                            market_id TEXT NOT NULL,
                            side TEXT NOT NULL,
                            order_type TEXT NOT NULL,
                            status TEXT NOT NULL,
                            leverage INTEGER NOT NULL,
                            quantity TEXT NOT NULL,
                            entry_price TEXT NOT NULL,
                            close_price TEXT NOT NULL,
                            realized_pnl TEXT NOT NULL,
                            roe TEXT NOT NULL,
                            close_reason TEXT,
                            trigger_price TEXT,
                            created_at TEXT NOT NULL,
                            updated_at TEXT NOT NULL
                        )
                        """
                    )
                }
            }
        val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE perps_orders ADD COLUMN pay_amount TEXT NOT NULL DEFAULT '0'")
                    connection.execSQL("DELETE FROM perps_orders")
                }
            }
        val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `descriptions` TEXT")
                }
            }
        val MIGRATION_6_7 =
            object : Migration(6, 7) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("CREATE TABLE IF NOT EXISTS `favorites` (`market_id` TEXT NOT NULL, `is_favored` INTEGER NOT NULL, `created_at` TEXT NOT NULL, PRIMARY KEY(`market_id`))")
                    connection.execSQL("CREATE TABLE IF NOT EXISTS `market_categories` (`market_id` TEXT NOT NULL, `category` INTEGER NOT NULL, PRIMARY KEY(`market_id`, `category`))")
                    connection.execSQL("CREATE INDEX IF NOT EXISTS `index_market_categories_category` ON `market_categories` (`category`)")
                }
            }
        val MIGRATION_7_8 =
            object : Migration(7, 8) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("DELETE FROM perps_orders")
                    connection.execSQL("ALTER TABLE `perps_orders` ADD COLUMN `fee_amount` TEXT NOT NULL DEFAULT '0'")
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `funding_interval_hours` INTEGER NOT NULL DEFAULT 0")
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `next_funding_at` TEXT NOT NULL DEFAULT ''")
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `open_interest` TEXT NOT NULL DEFAULT '0'")
                }
            }
        val MIGRATION_8_9 =
            object : Migration(8, 9) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `trade_volume_score_1d` INTEGER NOT NULL DEFAULT 0")
                }
            }
        val MIGRATION_9_10 =
            object : Migration(9, 10) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `perps_orders` ADD COLUMN `net_realized_pnl` TEXT NOT NULL DEFAULT ''")
                    connection.execSQL("ALTER TABLE `perps_orders` ADD COLUMN `net_roe` TEXT NOT NULL DEFAULT ''")
                    connection.execSQL("ALTER TABLE `perps_orders` ADD COLUMN `profit_share_amount` TEXT NOT NULL DEFAULT ''")
                }
            }

        val MIGRATION_10_11 =
            object : Migration(10, 11) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `positions` ADD COLUMN `estimated_close_fee` TEXT DEFAULT ''")
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `quantity_scale` INTEGER NOT NULL DEFAULT 0")
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `min_order_value` TEXT NOT NULL DEFAULT '0'")
                    connection.execSQL("DROP TABLE IF EXISTS `perps_orders`")
                    connection.execSQL("CREATE TABLE IF NOT EXISTS `perps_orders` (`order_id` TEXT NOT NULL, `position_id` TEXT NOT NULL, `market_id` TEXT NOT NULL, `side` TEXT NOT NULL, `order_type` TEXT NOT NULL, `status` TEXT NOT NULL, `leverage` INTEGER NOT NULL, `quantity` TEXT NOT NULL, `pay_amount` TEXT NOT NULL, `margin_amount` TEXT NOT NULL, `fee_amount` TEXT NOT NULL DEFAULT '0', `entry_price` TEXT NOT NULL, `close_price` TEXT NOT NULL, `realized_pnl` TEXT NOT NULL, `roe` TEXT NOT NULL, `net_realized_pnl` TEXT NOT NULL DEFAULT '', `net_roe` TEXT NOT NULL DEFAULT '', `profit_share_amount` TEXT NOT NULL DEFAULT '', `close_reason` TEXT, `trigger_price` TEXT, `created_at` TEXT NOT NULL, `updated_at` TEXT NOT NULL, PRIMARY KEY(`order_id`))")
                }
            }

        val MIGRATION_11_12 =
            object : Migration(11, 12) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `positions` ADD COLUMN `funding_amount` TEXT")
                }
            }

        val MIGRATION_12_13 =
            object : Migration(12, 13) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `markets` ADD COLUMN `fee_rate` TEXT NOT NULL DEFAULT ''")
                }
            }

        val MIGRATION_13_14 =
            object : Migration(13, 14) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE `positions` ADD COLUMN `leader_position_id` TEXT NOT NULL DEFAULT ''")
                    connection.execSQL("ALTER TABLE `positions` ADD COLUMN `max_decrease_margin` TEXT NOT NULL DEFAULT ''")
                }
            }

        @Suppress("DEPRECATION")
        fun getDatabase(
            context: Context,
            identityNumber: String,
        ): PerpsDatabase {
            val scopedIdentity = identityNumber.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("identityNumber is required for PerpsDatabase")
            synchronized(lock) {
                if (INSTANCE != null && currentIdentityNumber != scopedIdentity) {
                    INSTANCE?.close()
                    INSTANCE = null
                }
                if (INSTANCE == null) {
                    val dir = dbDir(context, scopedIdentity)
                    val builder = Room.databaseBuilder(
                        context,
                        PerpsDatabase::class.java,
                        File(dir, Constants.DataBase.PERPS_DB_NAME).absolutePath,
                    ).setDriver(ReportingAndroidSQLiteDriver("Perps", 13))
                        .addCallback(
                        object : Callback() {
                            override suspend fun onOpen(connection: SQLiteConnection) {
                                super.onOpen(connection)
                                connection.execSQL("PRAGMA synchronous = NORMAL")
                            }
                        },
                    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14)
                        .fallbackToDestructiveMigration()
                        .enableMultiInstanceInvalidation()
                        .setQueryCoroutineContext(
                            Executors.newFixedThreadPool(
                                max(2, min(Runtime.getRuntime().availableProcessors() - 1, 4)),
                            ).asCoroutineDispatcher(),
                        )
                    INSTANCE = builder.build()
                    currentIdentityNumber = scopedIdentity
                }
            }
            return INSTANCE as PerpsDatabase
        }
    }

    abstract fun perpsPositionDao(): PerpsPositionDao
    abstract fun perpsOrderDao(): PerpsOrderDao
    abstract fun perpsMarketDao(): PerpsMarketDao
    abstract fun perpsFavoriteDao(): PerpsFavoriteDao
    abstract fun perpsMarketCategoryDao(): PerpsMarketCategoryDao

    override fun close() {
        super.close()
        INSTANCE = null
        currentIdentityNumber = null
    }
}
