package one.mixin.android.repository

import android.content.Context
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.birbit.android.jobqueue.config.Configuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import one.mixin.android.Constants
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.WalletDatabase
import one.mixin.android.job.MixinJobManager
import one.mixin.android.ui.wallet.resolveRefreshedSnapshot
import one.mixin.android.vo.Address
import one.mixin.android.vo.SnapshotItem
import one.mixin.android.vo.safe.OutputState
import one.mixin.android.vo.safe.RawTransaction
import one.mixin.android.vo.safe.RawTransactionType
import one.mixin.android.vo.safe.SafeSnapshot
import one.mixin.android.vo.safe.SafeSnapshotType
import one.mixin.android.vo.safe.SafeWithdrawal
import one.mixin.android.vo.safe.Token
import one.mixin.android.vo.safe.toAssetItem
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class WithdrawalLabelMappingTest {
    private lateinit var main: MixinDatabase
    private lateinit var wallet: WalletDatabase
    private lateinit var jobs: MixinJobManager
    private lateinit var repository: TokenRepository

    private val ethChain = Constants.ChainId.ETHEREUM_CHAIN_ID
    private val baseChain = Constants.ChainId.Base
    private val solanaChain = Constants.ChainId.Solana
    private val rippleChain = Constants.ChainId.RIPPLE_CHAIN_ID
    private val time = "2026-12-28T00:00:00Z"

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        main = Room.inMemoryDatabaseBuilder(context, MixinDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        wallet = Room.inMemoryDatabaseBuilder(context, WalletDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        jobs = MixinJobManager(
            Configuration.Builder(context)
                .inTestMode()
                .minConsumerCount(0)
                .maxConsumerCount(1)
                .networkUtil { 0 }
                .build(),
        )
        repository = createRepository()
        main.tokenDao().insertSuspend(
            token("eth-asset", ethChain),
            token("base-asset", baseChain),
            token("sol-asset", solanaChain),
            token("xrp-asset", rippleChain),
        )
    }

    @After
    fun tearDown() = runBlocking {
        try {
            main.close()
            wallet.close()
        } finally {
            withContext(Dispatchers.IO) { jobs.destroy() }
        }
    }

    @Test
    fun crossChainIsolationPreventsMatchingAddressFromAnotherNetwork() = runBlocking {
        main.addressDao().insertListSuspend(
            listOf(
                address("eth-only", "eth-asset", ethChain, "0xAbCd", "Ethereum Vault", tag = null),
                address("eth-tagged", "eth-asset", ethChain, "0xAbCd", "Ethereum Tagged", tag = "Memo1"),
            ),
        )
        main.safeSnapshotDao().insertListSuspend(
            listOf(
                snapshot("base-untagged", "base-asset", "0xAbCd", createdAt = "2026-12-28T00:01:00Z"),
                snapshot("eth-untagged", "eth-asset", "0xAbCd", createdAt = "2026-12-28T00:02:00Z"),
                snapshot("base-tagged", "base-asset", "0xAbCd:Memo1", createdAt = "2026-12-28T00:03:00Z"),
                snapshot("eth-tagged-snap", "eth-asset", "0xAbCd:Memo1", createdAt = "2026-12-28T00:04:00Z"),
            ),
        )

        assertNull(repository.snapshotLocal("base-asset", "base-untagged")?.label)
        assertEquals("Ethereum Vault", repository.snapshotLocal("eth-asset", "eth-untagged")?.label)
        assertNull(repository.snapshotLocal("base-asset", "base-tagged")?.label)
        assertEquals("Ethereum Tagged", repository.snapshotLocal("eth-asset", "eth-tagged-snap")?.label)

        val recent = repository.recentSnapshotsLimit().awaitFirst().associateBy { it.snapshotId }
        assertNull(recent["base-untagged"]?.label)
        assertEquals("Ethereum Vault", recent["eth-untagged"]?.label)
        assertNull(recent["base-tagged"]?.label)
        assertEquals("Ethereum Tagged", recent["eth-tagged-snap"]?.label)

        // Uncached asset without known chain must not match an entry from another chain.
        val uncached = requireNotNull(main.safeSnapshotDao().findSnapshotById("eth-untagged"))
            .copy(assetId = "uncached-asset", label = null)
        assertNull(repository.mapSnapshotItem(uncached).label)
        assertEquals("Ethereum Vault", repository.mapSnapshotItem(uncached, ethChain).label)
    }

    @Test
    fun localTaggedWithdrawalUsesRawTransactionReceiverInsteadOfUntaggedLabel() = runBlocking {
        main.addressDao().insertListSuspend(
            listOf(
                address("xrp-plain", "xrp-asset", rippleChain, "rDest", "Untagged Exchange", tag = null),
                address("xrp-tagged", "xrp-asset", rippleChain, "rDest", "Tagged Exchange", tag = "Memo2"),
            ),
        )
        main.safeSnapshotDao().insertListSuspend(
            listOf(
                snapshot(
                    id = "local-tagged-unlisted",
                    assetId = "xrp-asset",
                    receiver = "rDest",
                    type = SafeSnapshotType.withdrawal.name,
                    traceId = "trace-unlisted",
                    withdrawalHash = "",
                    createdAt = "2026-12-28T00:01:00Z",
                ),
                snapshot(
                    id = "local-tagged-listed",
                    assetId = "xrp-asset",
                    receiver = "rDest",
                    type = SafeSnapshotType.withdrawal.name,
                    traceId = "trace-listed",
                    withdrawalHash = "",
                    createdAt = "2026-12-28T00:02:00Z",
                ),
                snapshot(
                    id = "local-untagged",
                    assetId = "xrp-asset",
                    receiver = "rDest",
                    type = SafeSnapshotType.withdrawal.name,
                    traceId = "trace-plain",
                    withdrawalHash = "",
                    createdAt = "2026-12-28T00:03:00Z",
                ),
                snapshot(
                    id = "local-no-raw",
                    assetId = "xrp-asset",
                    receiver = "rDest",
                    type = SafeSnapshotType.withdrawal.name,
                    traceId = "trace-missing",
                    withdrawalHash = "",
                    createdAt = "2026-12-28T00:04:00Z",
                ),
            ),
        )
        main.rawTransactionDao().insertListSuspend(
            listOf(
                RawTransaction("trace-unlisted", "raw", "rDest:Memo1", RawTransactionType.WITHDRAWAL, OutputState.signed, time, null),
                RawTransaction("trace-listed", "raw", "rDest:Memo2", RawTransactionType.WITHDRAWAL, OutputState.unspent, time, null),
                RawTransaction("trace-plain", "raw", "rDest", RawTransactionType.WITHDRAWAL, OutputState.signed, time, null),
                RawTransaction("trace-missing", "raw", "rDest:FeeShouldBeIgnored", RawTransactionType.FEE, OutputState.signed, time, null),
            ),
        )

        assertNull(repository.snapshotLocal("xrp-asset", "local-tagged-unlisted")?.label)
        assertEquals("Tagged Exchange", repository.snapshotLocal("xrp-asset", "local-tagged-listed")?.label)
        assertEquals("Untagged Exchange", repository.snapshotLocal("xrp-asset", "local-untagged")?.label)
        assertEquals("Untagged Exchange", repository.snapshotLocal("xrp-asset", "local-no-raw")?.label)

        val recent = repository.recentSnapshotsLimit().awaitFirst().associateBy { it.snapshotId }
        assertNull(recent["local-tagged-unlisted"]?.label)
        assertEquals("Tagged Exchange", recent["local-tagged-listed"]?.label)
        assertEquals("Untagged Exchange", recent["local-untagged"]?.label)
        assertEquals("Untagged Exchange", recent["local-no-raw"]?.label)
    }

    @Test
    fun refreshIncompleteSnapshotRecomputesLabelWhenRefreshedReceiverChanges() = runBlocking {
        main.addressDao().insertListSuspend(
            listOf(
                address("xrp-plain", "xrp-asset", rippleChain, "rDest", "Untagged Exchange", tag = null),
                address("xrp-tagged", "xrp-asset", rippleChain, "rDest", "Tagged Exchange", tag = "Memo2"),
            ),
        )
        main.safeSnapshotDao().insertSuspend(
            snapshot(
                id = "pending-tagged",
                assetId = "xrp-asset",
                receiver = "rDest",
                type = SafeSnapshotType.withdrawal.name,
                traceId = "trace-refresh",
                withdrawalHash = "",
            ),
        )
        val xrpToken = token("xrp-asset", rippleChain).toAssetItem()
        val stalePending = requireNotNull(main.safeSnapshotDao().findSnapshotById("pending-tagged"))
            .copy(label = "Untagged Exchange")

        // Server returns tagged receiver with no matching address book entry: stale untagged label must be cleared.
        val refreshedUnlisted = stalePending.copy(
            type = SafeSnapshotType.snapshot.name,
            withdrawal = SafeWithdrawal("tx-hash-1", "rDest:Memo1"),
            label = null,
        )
        val resolvedUnlisted = resolveRefreshedSnapshot(
            snapshot = stalePending,
            asset = xrpToken,
            refreshSnapshot = { refreshedUnlisted },
            mapSnapshot = repository::mapSnapshotItem,
        )
        assertNotNull(resolvedUnlisted)
        assertNull(resolvedUnlisted.label)

        // Server returns tagged receiver matching a tagged entry: label must update to the tagged entry.
        val refreshedListed = stalePending.copy(
            type = SafeSnapshotType.snapshot.name,
            withdrawal = SafeWithdrawal("tx-hash-2", "rDest:Memo2"),
            label = null,
        )
        val resolvedListed = resolveRefreshedSnapshot(
            snapshot = stalePending,
            asset = xrpToken,
            refreshSnapshot = { refreshedListed },
            mapSnapshot = repository::mapSnapshotItem,
        )
        assertNotNull(resolvedListed)
        assertEquals("Tagged Exchange", resolvedListed.label)

        // Server confirms untagged receiver: untagged label is resolved accurately.
        val refreshedPlain = stalePending.copy(
            type = SafeSnapshotType.snapshot.name,
            withdrawal = SafeWithdrawal("tx-hash-3", "rDest"),
            label = null,
        )
        val resolvedPlain = resolveRefreshedSnapshot(
            snapshot = stalePending,
            asset = xrpToken,
            refreshSnapshot = { refreshedPlain },
            mapSnapshot = repository::mapSnapshotItem,
        )
        assertNotNull(resolvedPlain)
        assertEquals("Untagged Exchange", resolvedPlain.label)
    }

    @Test
    fun addressBookMatchingNormalizesNullTagsAndMatchesEvmCaseInsensitivelyWithCaseSensitiveTags() = runBlocking {
        val evmChecksum = "0xAbCdEf1234567890AbCdEf1234567890AbCdEf12"
        main.addressDao().insertListSuspend(
            listOf(
                address("eth-null-tag", "eth-asset", ethChain, evmChecksum, "ETH Null Tag", tag = null),
                address("eth-empty-tag", "eth-asset", ethChain, "0x1111AaBb", "ETH Empty Tag", tag = ""),
                address("eth-tagged", "eth-asset", ethChain, "0x2222CcDd", "ETH Tagged", tag = "TagCase"),
                address("sol-null-tag", "sol-asset", solanaChain, "SolMixedCase", "Sol Wallet", tag = null),
                address("colon-dest", "xrp-asset", rippleChain, "bitcoincash:qq123", "Colon Dest", tag = null),
            ),
        )

        // NULL tag matches empty-string lookup and EVM checksum casing is ignored.
        assertEquals("ETH Null Tag", repository.findAddressByDestination(evmChecksum.lowercase(), "", ethChain))
        assertEquals("ETH Null Tag", repository.findAddressByDestination(evmChecksum.uppercase(), "", ethChain))
        assertEquals("ETH Empty Tag", repository.findAddressByDestination("0x1111aabb", "", ethChain))

        // EVM destination ignores case while tag remains case-sensitive.
        assertEquals("ETH Tagged", repository.findAddressByDestination("0x2222ccdd", "TagCase", ethChain))
        assertNull(repository.findAddressByDestination("0x2222ccdd", "tagcase", ethChain))
        assertNull(repository.findAddressByDestination("0x2222ccdd", "", ethChain))

        // Non-EVM destination remains case-sensitive while NULL tag still normalizes to empty string.
        assertEquals("Sol Wallet", repository.findAddressByDestination("SolMixedCase", "", solanaChain))
        assertNull(repository.findAddressByDestination("solmixedcase", "", solanaChain))

        // Chain-less lookup preserves NULL tag normalization, EVM case-insensitivity, and tag/non-EVM case-sensitivity.
        assertEquals("ETH Null Tag", repository.findAddressByDestination(evmChecksum.lowercase(), "", null))
        assertEquals("ETH Tagged", repository.findAddressByDestination("0x2222ccdd", "TagCase", null))
        assertNull(repository.findAddressByDestination("0x2222ccdd", "tagcase", null))
        assertNull(repository.findAddressByDestination("solmixedcase", "", null))

        // End-to-end mapSnapshotItem verification.
        main.safeSnapshotDao().insertListSuspend(
            listOf(
                snapshot("evm-lower", "eth-asset", evmChecksum.lowercase()),
                snapshot("evm-tagged-ok", "eth-asset", "0x2222ccdd:TagCase"),
                snapshot("evm-tagged-wrong-case", "eth-asset", "0x2222ccdd:tagcase"),
                snapshot("sol-exact", "sol-asset", "SolMixedCase"),
                snapshot("sol-wrong-case", "sol-asset", "solmixedcase"),
                snapshot("colon-exact", "xrp-asset", "bitcoincash:qq123"),
            ),
        )
        assertEquals("ETH Null Tag", repository.snapshotLocal("eth-asset", "evm-lower")?.label)
        assertEquals("ETH Tagged", repository.snapshotLocal("eth-asset", "evm-tagged-ok")?.label)
        assertNull(repository.snapshotLocal("eth-asset", "evm-tagged-wrong-case")?.label)
        assertEquals("Sol Wallet", repository.snapshotLocal("sol-asset", "sol-exact")?.label)
        assertNull(repository.snapshotLocal("sol-asset", "sol-wrong-case")?.label)
        assertEquals("Colon Dest", repository.snapshotLocal("xrp-asset", "colon-exact")?.label)
    }

    private suspend fun <T> LiveData<T>.awaitFirst(): T = withTimeout(5_000) {
        val latch = CountDownLatch(1)
        var result: T? = null
        val observer = Observer<T> { value ->
            result = value
            latch.countDown()
        }
        observeForever(observer)
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (latch.count > 0 && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                if (latch.await(20, TimeUnit.MILLISECONDS)) {
                    break
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            requireNotNull(result) { "Timed out waiting for LiveData value" }
        } finally {
            removeObserver(observer)
        }
    }

    private fun token(assetId: String, chainId: String) = Token(
        assetId = assetId,
        asset = assetId,
        symbol = "SYM",
        name = assetId,
        iconUrl = "",
        priceBtc = "0",
        priceUsd = "0",
        chainId = chainId,
        changeUsd = "0",
        changeBtc = "0",
        confirmations = 1,
        assetKey = "key",
        dust = "0",
        collectionHash = null,
        precision = 18,
    )

    private fun address(
        id: String,
        assetId: String,
        chainId: String,
        destination: String,
        label: String,
        tag: String?,
    ) = Address(
        addressId = id,
        type = "address",
        assetId = assetId,
        chainId = chainId,
        destination = destination,
        label = label,
        updatedAt = time,
        tag = tag,
        dust = null,
    )

    private fun snapshot(
        id: String,
        assetId: String,
        receiver: String,
        type: String = SafeSnapshotType.snapshot.name,
        traceId: String? = "trace-$id",
        withdrawalHash: String = "hash-$id",
        createdAt: String = time,
    ) = SafeSnapshot(
        snapshotId = id,
        type = type,
        assetId = assetId,
        amount = "-1",
        userId = "user-1",
        opponentId = "",
        memo = "",
        transactionHash = "tx-$id",
        createdAt = createdAt,
        traceId = traceId,
        confirmations = null,
        openingBalance = null,
        closingBalance = null,
        deposit = null,
        withdrawal = SafeWithdrawal(withdrawalHash, receiver),
        inscriptionHash = null,
    )

    private fun createRepository() = TokenRepository(
        appDatabase = main,
        walletDatabase = wallet,
        tokenService = unavailableService(),
        assetService = unavailableService(),
        utxoService = unavailableService(),
        userService = unavailableService(),
        routeService = unavailableService(),
        tokenDao = main.tokenDao(),
        tokensExtraDao = main.tokensExtraDao(),
        safeSnapshotDao = main.safeSnapshotDao(),
        addressDao = main.addressDao(),
        addressService = unavailableService(),
        hotAssetDao = main.topAssetDao(),
        traceDao = main.traceDao(),
        chainDao = main.chainDao(),
        depositDao = main.depositDao(),
        rawTransactionDao = main.rawTransactionDao(),
        outputDao = main.outputDao(),
        userDao = main.userDao(),
        inscriptionDao = main.inscriptionDao(),
        inscriptionCollectionDao = main.inscriptionCollectionDao(),
        historyPriceDao = main.historyPriceDao(),
        marketDao = main.marketDao(),
        marketCoinDao = main.marketCoinDao(),
        marketFavoredDao = main.marketFavoredDao(),
        marketCapRankDao = main.marketCapRankDao(),
        marketCategoryDao = main.marketCategoryDao(),
        alertDao = main.alertDao(),
        orderDao = wallet.orderDao(),
        web3TokenDao = wallet.web3TokenDao(),
        web3TransactionDao = wallet.web3TransactionDao(),
        web3RawTransactionDao = wallet.web3RawTransactionDao(),
        walletOutputDao = wallet.walletOutputDao(),
        web3WalletDao = wallet.web3WalletDao(),
        jobManager = jobs,
        web3AddressDao = wallet.web3AddressDao(),
    )

    private inline fun <reified T> unavailableService(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { _, method, _ ->
        error("Unexpected network call: ${method.name}")
    } as T
}
