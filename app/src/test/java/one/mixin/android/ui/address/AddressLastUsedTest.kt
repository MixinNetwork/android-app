package one.mixin.android.ui.address

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.MixinDatabaseMigrations
import one.mixin.android.db.WalletDatabase
import one.mixin.android.db.web3.vo.AssetChange
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.db.web3.vo.Web3Transaction
import one.mixin.android.db.web3.vo.Web3Wallet
import one.mixin.android.repository.AddressMatchKey
import one.mixin.android.repository.formatAddressLastUsedAt
import one.mixin.android.vo.Address
import one.mixin.android.vo.WalletCategory
import one.mixin.android.vo.safe.OutputState
import one.mixin.android.vo.safe.RawTransactionType
import one.mixin.android.vo.safe.Token
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.threeten.bp.Instant
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AddressLastUsedTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var db: MixinDatabase
    private val chain = Constants.ChainId.ETHEREUM_CHAIN_ID
    private val time = "2026-10-29T00:00:00Z"
    private val address = Address("saved", "address", "asset", chain, "0xAbCd", "Contact", time, null, null)

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.Unconfined)
            .allowMainThreadQueries()
            .build()
        db.tokenDao().insertSuspend(token("asset"))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun serverSyncKeepsLocalLastUsedForSameRecipientAndResetsWhenRecipientChanges() = runBlocking {
        val dao = db.addressDao()
        dao.insertKeepingLastUsed(listOf(address))
        dao.markUsed(chain, "0xabcd", "", ignoreCase = true, usedAt = "2026-01-01T00:00:00.100Z")
        val expected = formatAddressLastUsedAt(Instant.parse("2026-01-01T00:00:00.100Z"))

        // Label and EVM casing updates preserve last_used_at.
        dao.insertKeepingLastUsed(listOf(address.copy(label = "Renamed", destination = "0xabcd", dust = "0.01")))
        val renamed = requireNotNull(dao.findAddressById(address.addressId, chain))
        assertEquals("Renamed", renamed.label)
        assertEquals(expected, renamed.lastUsedAt)

        // Changing tag resets last_used_at to unused.
        dao.insertKeepingLastUsed(listOf(address.copy(tag = "123")))
        assertNull(dao.findAddressById(address.addressId, chain)?.lastUsedAt)

        // Changing destination resets last_used_at to unused.
        dao.markUsed(chain, "0xAbCd", "123", ignoreCase = true, usedAt = "2026-01-02T00:00:00Z")
        dao.insertKeepingLastUsed(listOf(address.copy(destination = "0x9999", tag = "123")))
        assertNull(dao.findAddressById(address.addressId, chain)?.lastUsedAt)
    }

    @Test
    fun markUsedMatchesEvmCaseAndExactTagAndNeverGoesBack() = runBlocking {
        val dao = db.addressDao()
        val tagged = address.copy(addressId = "tagged", tag = "Tag")
        val other = address.copy(addressId = "other", chainId = "other-chain")
        dao.insertKeepingLastUsed(listOf(address, tagged, other))

        dao.markUsed(chain, "0xabcd", "", ignoreCase = true, usedAt = "2026-01-01T00:00:00.200Z")
        dao.markUsed(chain, "0xabcd", "", ignoreCase = true, usedAt = "2026-01-01T00:00:00.150Z")
        dao.markUsed(chain, "0xAbCd", "tag", ignoreCase = true, usedAt = "2026-01-01T00:00:00.300Z")

        assertEquals(
            formatAddressLastUsedAt(Instant.parse("2026-01-01T00:00:00.200Z")),
            dao.findAddressById("saved", chain)?.lastUsedAt,
        )
        assertNull(dao.findAddressById("tagged", chain)?.lastUsedAt)
        assertNull(dao.findAddressById("other", "other-chain")?.lastUsedAt)

        // Non-EVM is case-sensitive.
        dao.markUsed("other-chain", "0xabcd", "", ignoreCase = false, usedAt = "2026-01-01T00:00:00.400Z")
        assertNull(dao.findAddressById("other", "other-chain")?.lastUsedAt)

        // Sub-millisecond / nanosecond and offset timestamps compare accurately.
        dao.markUsed(chain, "0xabcd", "", ignoreCase = true, usedAt = "2026-01-01T00:00:00.200000001Z")
        assertEquals(
            "2026-01-01T00:00:00.200000001Z",
            dao.findAddressById("saved", chain)?.lastUsedAt,
        )
        dao.markUsed(chain, "0xabcd", "", ignoreCase = true, usedAt = "2026-01-01T08:00:00.200000002+08:00")
        assertEquals(
            "2026-01-01T00:00:00.200000002Z",
            dao.findAddressById("saved", chain)?.lastUsedAt,
        )
    }

    @Test
    fun unsyncedSendDoesNotCarryOverWhenAddressArrivesLater() = runBlocking {
        val dao = db.addressDao()
        dao.markUsed(chain, "0xabcd", "", ignoreCase = true, usedAt = "2026-01-01T00:00:00.500Z")
        dao.insertKeepingLastUsed(listOf(address))
        assertNull(dao.findAddressById(address.addressId, chain)?.lastUsedAt)
    }

    @Test
    fun sortingPlacesUsedByLastUsedDescThenUnusedByUpdatedAtDesc() = runBlocking {
        val dao = db.addressDao()
        val usedOlder = address.copy(addressId = "used-older", destination = "0x1111", updatedAt = "2026-10-30T00:00:00Z")
        val usedNewer = address.copy(addressId = "used-newer", destination = "0x2222", updatedAt = "2026-10-01T00:00:00Z")
        val usedNanoNewer = address.copy(addressId = "used-nano", destination = "0x3333", updatedAt = "2026-09-01T00:00:00Z")
        val unusedNewer = address.copy(addressId = "unused-newer", destination = "0x4444", updatedAt = "2026-10-29T00:00:00Z")
        val unusedOlder = address.copy(addressId = "unused-older", destination = "0x5555", updatedAt = "2026-10-28T00:00:00Z")
        dao.insertKeepingLastUsed(listOf(usedOlder, usedNewer, usedNanoNewer, unusedNewer, unusedOlder))

        dao.markUsed(chain, "0x1111", "", ignoreCase = true, usedAt = "2026-02-01T00:00:00Z")
        dao.markUsed(chain, "0x2222", "", ignoreCase = true, usedAt = "2026-02-01T00:00:00.900123455Z")
        dao.markUsed(chain, "0x3333", "", ignoreCase = true, usedAt = "2026-02-01T00:00:00.900123456Z")

        val expectedIds = listOf("used-nano", "used-newer", "used-older", "unused-newer", "unused-older")
        assertEquals(expectedIds, dao.addressesFlow(chain).first().map { it.addressId })
        assertEquals(expectedIds, dao.allAddressesFlow().first().map { it.addressId })
        assertEquals(expectedIds, dao.allAddresses().read().map { it.id })
    }

    @Test
    fun matchKeyPrefersExactUntaggedAndHandlesColonsInDestinationOrTag() {
        val keys = setOf(
            AddressMatchKey.create("chain", "bitcoincash:qq123", ""),
            AddressMatchKey.create("chain", "dest", "tag:with:colon"),
            AddressMatchKey.create(chain, "0xAbCd", "Tag"),
        )
        assertEquals(
            AddressMatchKey.create("chain", "bitcoincash:qq123", ""),
            AddressMatchKey.matching("chain", "bitcoincash:qq123", keys),
        )
        assertEquals(
            AddressMatchKey.create("chain", "dest", "tag:with:colon"),
            AddressMatchKey.matching("chain", "dest:tag:with:colon", keys),
        )
        assertEquals(
            AddressMatchKey.create(chain, "0xabcd", "Tag"),
            AddressMatchKey.matching(chain, "0xABCD:Tag", keys),
        )
        assertNull(AddressMatchKey.matching(chain, "0xABCD:tag", keys))
    }

    @Test
    fun migration73To74BackfillsFromPrivacyWithdrawalsAndNonWatchWeb3History() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbDir = temporaryFolder.newFolder("account-db")
        val mainDbFile = File(dbDir, Constants.DataBase.DB_NAME)
        val web3DbFile = File(dbDir, Constants.DataBase.WEB3_DB_NAME)

        // Seed sibling web3.db with classic wallet + watch wallet transactions.
        val web3Db = Room.databaseBuilder(context, WalletDatabase::class.java, web3DbFile.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        try {
            web3Db.web3WalletDao().insertListSuspend(
                listOf(
                    Web3Wallet("classic-wallet", WalletCategory.CLASSIC.value, "Classic", time, time),
                    Web3Wallet("watch-wallet", WalletCategory.WATCH_ADDRESS.value, "Watch", time, time),
                ),
            )
            web3Db.web3AddressDao().insertListSuspend(
                listOf(
                    Web3Address("addr-evm", "classic-wallet", chain, "0xOwnerClassic", null, time),
                    Web3Address("addr-sol", "classic-wallet", Constants.ChainId.Solana, "SolOwner", null, time),
                    Web3Address("addr-watch", "watch-wallet", chain, "0xOwnerWatch", null, time),
                ),
            )
            web3Db.web3TransactionDao().insertListSuspend(
                listOf(
                    // Shared EVM address used on Base chain (should count for Base address).
                    Web3Transaction(
                        transactionHash = "tx-base-ok",
                        chainId = Constants.ChainId.Base,
                        address = "0xownerclassic",
                        transactionType = "transfer_out",
                        status = "success",
                        blockNumber = 1,
                        fee = "0",
                        senders = emptyList(),
                        receivers = listOf(AssetChange("base", "1", "0xownerclassic", "0xbaseaddr")),
                        sendAssetId = "base",
                        transactionAt = "2026-04-01T10:00:00.500Z",
                        createdAt = time,
                        updatedAt = time,
                    ),
                    // Watch wallet transfer to same address at a later date MUST be ignored.
                    Web3Transaction(
                        transactionHash = "tx-watch-ignored",
                        chainId = Constants.ChainId.Base,
                        address = "0xownerwatch",
                        transactionType = "transfer_out",
                        status = "success",
                        blockNumber = 2,
                        fee = "0",
                        senders = emptyList(),
                        receivers = listOf(AssetChange("base", "1", "0xownerwatch", "0xbaseaddr")),
                        sendAssetId = "base",
                        transactionAt = "2026-05-01T10:00:00Z",
                        createdAt = time,
                        updatedAt = time,
                    ),
                    // Failed and incoming transfers MUST be ignored.
                    Web3Transaction(
                        transactionHash = "tx-failed",
                        chainId = chain,
                        address = "0xownerclassic",
                        transactionType = "transfer_out",
                        status = "failed",
                        blockNumber = 3,
                        fee = "0",
                        senders = emptyList(),
                        receivers = listOf(AssetChange("asset", "1", "0xownerclassic", "0xAbCd")),
                        sendAssetId = "asset",
                        transactionAt = "2026-06-01T00:00:00Z",
                        createdAt = time,
                        updatedAt = time,
                    ),
                    Web3Transaction(
                        transactionHash = "tx-transfer-in",
                        chainId = chain,
                        address = "0xownerclassic",
                        transactionType = "transfer_in",
                        status = "success",
                        blockNumber = 4,
                        fee = "0",
                        senders = listOf(AssetChange("asset", "1", "0xAbCd", "0xownerclassic")),
                        receivers = listOf(AssetChange("asset", "1", "0xAbCd", "0xownerclassic")),
                        receiveAssetId = "asset",
                        transactionAt = "2026-06-02T00:00:00Z",
                        createdAt = time,
                        updatedAt = time,
                    ),
                    // Web3 transfer must NOT backfill tagged addresses.
                    Web3Transaction(
                        transactionHash = "tx-sol-untagged",
                        chainId = Constants.ChainId.Solana,
                        address = "SolOwner",
                        transactionType = "transfer_out",
                        status = "success",
                        blockNumber = 5,
                        fee = "0",
                        senders = emptyList(),
                        receivers = listOf(AssetChange("sol", "1", "SolOwner", "SolDest")),
                        sendAssetId = "sol",
                        transactionAt = "2026-04-10T00:00:00Z",
                        createdAt = time,
                        updatedAt = time,
                    ),
                ),
            )
        } finally {
            web3Db.close()
        }

        // Seed v73 mixin.db from exported schema.
        createLegacyV73MixinDatabase(mainDbFile) { legacy ->
            legacy.execSQL(
                "INSERT INTO tokens(asset_id, kernel_asset_id, symbol, name, icon_url, price_btc, price_usd, chain_id, change_usd, change_btc, confirmations, asset_key, dust, precision) " +
                    "VALUES('eth-asset', 'k1', 'ETH', 'Ethereum', '', '1', '1', '$chain', '0', '0', 1, '', '0', 18)",
            )
            legacy.execSQL(
                "INSERT INTO tokens(asset_id, kernel_asset_id, symbol, name, icon_url, price_btc, price_usd, chain_id, change_usd, change_btc, confirmations, asset_key, dust, precision) " +
                    "VALUES('xrp-asset', 'k2', 'XRP', 'Ripple', '', '1', '1', '${Constants.ChainId.RIPPLE_CHAIN_ID}', '0', '0', 1, '', '0', 6)",
            )
            legacy.execSQL(
                "INSERT INTO addresses(address_id, type, asset_id, chain_id, destination, label, updated_at, tag, dust) VALUES" +
                    "('eth-untagged', 'address', 'eth-asset', '$chain', '0xAbCd', 'ETH', '$time', NULL, NULL)," +
                    "('base-untagged', 'address', 'base-asset', '${Constants.ChainId.Base}', '0xBaseAddr', 'Base', '$time', '', NULL)," +
                    "('xrp-tagged', 'address', 'xrp-asset', '${Constants.ChainId.RIPPLE_CHAIN_ID}', 'rDest', 'XRP Tag', '$time', 'Memo1', NULL)," +
                    "('xrp-untagged', 'address', 'xrp-asset', '${Constants.ChainId.RIPPLE_CHAIN_ID}', 'rDest', 'XRP Plain', '$time', NULL, NULL)," +
                    "('sol-tagged', 'address', 'sol-asset', '${Constants.ChainId.Solana}', 'SolDest', 'Sol Tag', '$time', 'Tag1', NULL)," +
                    "('unused', 'address', 'eth-asset', '$chain', '0x9999', 'Unused', '$time', NULL, NULL)",
            )
            // Server snapshot withdrawal (EVM case-insensitive, fractional nanos) + pending snapshot (ignored).
            legacy.execSQL(
                "INSERT INTO safe_snapshots(snapshot_id, type, asset_id, amount, user_id, opponent_id, memo, transaction_hash, created_at, trace_id, withdrawal) VALUES" +
                    "('s1', 'snapshot', 'eth-asset', '-1', 'u', '', '', 'h1', '2026-02-01T00:00:00Z', 't1', '{\"withdrawal_hash\":\"w1\",\"receiver\":\"0xabcd\"}')," +
                    "('s2', 'snapshot', 'eth-asset', '-1', 'u', '', '', 'h2', '2026-02-01T00:00:00.900123456Z', 't2', '{\"withdrawal_hash\":\"w2\",\"receiver\":\"0xABCD\"}')," +
                    "('s3', 'pending', 'eth-asset', '-1', 'u', '', '', 'h3', '2026-09-01T00:00:00Z', 't3', '{\"withdrawal_hash\":\"\",\"receiver\":\"0xabcd\"}')," +
                    // Local signed withdrawal to tagged XRP address: s.withdrawal omits tag, raw_transactions has full destination:tag.
                    "('s4', 'withdrawal', 'xrp-asset', '-1', 'u', '', '', 'h4', '2026-03-01T12:00:00Z', 'trace-signed-tagged', '{\"withdrawal_hash\":\"\",\"receiver\":\"rDest\"}')," +
                    // Unspent local withdrawal placeholder MUST be ignored.
                    "('s5', 'withdrawal', 'xrp-asset', '-1', 'u', '', '', 'h5', '2026-08-01T12:00:00Z', 'trace-unspent', '{\"withdrawal_hash\":\"\",\"receiver\":\"rDest\"}')",
            )
            legacy.execSQL(
                "INSERT INTO raw_transactions(request_id, raw_transaction, receiver_id, type, state, created_at) VALUES" +
                    "('trace-signed-tagged', 'raw1', 'rDest:Memo1', ${RawTransactionType.WITHDRAWAL.value}, '${OutputState.signed.name}', '2026-03-01T12:00:00Z')," +
                    "('trace-unspent', 'raw2', 'rDest', ${RawTransactionType.WITHDRAWAL.value}, '${OutputState.unspent.name}', '2026-08-01T12:00:00Z')",
            )
        }

        val migrated = Room.databaseBuilder(context, MixinDatabase::class.java, mainDbFile.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(MixinDatabaseMigrations.MIGRATION_73_74)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migrated.addressDao()
            assertEquals("2026-02-01T00:00:00.900123456Z", dao.findAddressById("eth-untagged", chain)?.lastUsedAt)
            assertEquals("2026-04-01T10:00:00.500000000Z", dao.findAddressById("base-untagged", Constants.ChainId.Base)?.lastUsedAt)
            assertEquals("2026-03-01T12:00:00.000000000Z", dao.findAddressById("xrp-tagged", Constants.ChainId.RIPPLE_CHAIN_ID)?.lastUsedAt)
            assertNull(dao.findAddressById("xrp-untagged", Constants.ChainId.RIPPLE_CHAIN_ID)?.lastUsedAt)
            assertNull(dao.findAddressById("sol-tagged", Constants.ChainId.Solana)?.lastUsedAt)
            assertNull(dao.findAddressById("unused", chain)?.lastUsedAt)
            assertEquals(Constants.AssetLevel.UNKNOWN, migrated.tokenDao().findTokenByAsset("k1")?.level)
        } finally {
            migrated.close()
        }
    }

    private fun createLegacyV73MixinDatabase(
        file: File,
        seed: (SQLiteDatabase) -> Unit,
    ) {
        val schemaDirectory = listOf(
            File("schemas/googlePlay/${MixinDatabase::class.java.name}"),
            File("app/schemas/googlePlay/${MixinDatabase::class.java.name}"),
        ).first(File::isDirectory)
        val schema = JsonParser.parseString(File(schemaDirectory, "73.json").readText())
            .asJsonObject
            .getAsJsonObject("database")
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
            legacy.version = 73
            seed(legacy)
        }
    }

    private fun <T> LiveData<T>.read(): T {
        val observer = Observer<T> {}
        observeForever(observer)
        try {
            shadowOf(Looper.getMainLooper()).idle()
            return requireNotNull(value)
        } finally {
            removeObserver(observer)
        }
    }

    private fun token(assetId: String) = Token(assetId, assetId, "SYM", assetId, "", "0", "0", chain, "0", "0", 0, "key", "0", null, 18)
}
