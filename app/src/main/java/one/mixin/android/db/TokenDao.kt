package one.mixin.android.db

import androidx.lifecycle.LiveData
import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.RoomWarnings
import androidx.room3.Update
import kotlinx.coroutines.flow.Flow
import one.mixin.android.Constants
import one.mixin.android.db.BaseDao.Companion.ESCAPE_SUFFIX
import one.mixin.android.vo.AssetBalance
import one.mixin.android.vo.PrivacyAssetMeta
import one.mixin.android.vo.PriceAndChange
import one.mixin.android.vo.TokenEntry
import one.mixin.android.vo.WalletHomeTokenSummary
import one.mixin.android.vo.safe.Token
import one.mixin.android.vo.safe.TokenSearchUpdate
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.vo.safe.UnifiedAssetItem

@Dao
@SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
interface TokenDao : BaseDao<Token> {
    companion object {
        const val PREFIX_ASSET_ITEM =
            """
            SELECT a1.asset_id AS assetId, a1.symbol, a1.name, a1.icon_url AS iconUrl, COALESCE(ae.balance,'0') as balance,
            a1.price_btc AS priceBtc, a1.price_usd AS priceUsd,
            a1.chain_id AS chainId, a1.change_usd AS changeUsd, a1.change_btc AS changeBtc, ae.hidden,
            a1.confirmations,c.icon_url AS chainIconUrl, c.symbol as chainSymbol, c.name as chainName,
            a1.asset_key AS assetKey, a1.dust AS dust, c.withdrawal_memo_possibility AS withdrawalMemoPossibility, a1.collection_hash as collectionHash,
            a1.precision, a1.primitive_asset_id AS primitiveAssetId
            FROM tokens a1 
            LEFT JOIN chains c ON a1.chain_id = c.chain_id
            LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id 
           """
        const val POSTFIX =
            " ORDER BY COALESCE(ae.balance * a1.price_usd, 0) DESC, COALESCE(cast(ae.balance AS REAL), 0) DESC, cast(a1.price_usd AS REAL) DESC, a1.name ASC"
        const val POSTFIX_ASSET_ITEM =
            " ORDER BY (CASE WHEN a1.icon_url = :defaultIconUrl THEN 1 ELSE 0 END) ASC, COALESCE(ae.balance * a1.price_usd, 0) DESC, COALESCE(cast(ae.balance AS REAL), 0) DESC, cast(a1.price_usd AS REAL) DESC, a1.name ASC, c.name ASC"
        const val NOT_PRIMITIVE_ASSET = "(a1.primitive_asset_id IS NULL OR a1.primitive_asset_id = '')"
        const val POSTFIX_ASSET_ITEM_NOT_HIDDEN =
            " WHERE (ae.hidden IS NULL OR NOT ae.hidden) AND $NOT_PRIMITIVE_ASSET $POSTFIX_ASSET_ITEM"
    }

    @Query("$PREFIX_ASSET_ITEM WHERE $NOT_PRIMITIVE_ASSET")
    fun assetFlow(): Flow<List<TokenItem>>

    @Query("SELECT a1.* FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id $POSTFIX")
    fun assets(): LiveData<List<Token>>

    @Query("SELECT a1.* FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id WHERE balance > 0 $POSTFIX")
    fun assetsWithBalance(): LiveData<List<Token>>

    @Query("SELECT a1.* FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id WHERE balance > 0 $POSTFIX")
    suspend fun simpleAssetsWithBalance(): List<Token>

    @Query("SELECT a1.asset_id, a1.chain_id, ae.balance, a1.symbol, a1.name, a1.icon_url FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id WHERE balance > 0 $POSTFIX")
    suspend fun tokenEntry(): List<TokenEntry>

    @Query("SELECT a1.asset_id, a1.chain_id, ae.balance, a1.symbol, a1.name, a1.icon_url FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id WHERE a1.asset_id IN (:ids)")
    suspend fun tokenEntry(ids: Array<String>): List<TokenEntry>

    @Query("SELECT asset_id FROM tokens WHERE kernel_asset_id = :asset")
    suspend fun checkAssetExists(asset: String): String?

    @Query("SELECT * FROM tokens WHERE kernel_asset_id = :asset")
    suspend fun findTokenByAsset(asset: String): Token?

    @Query("$PREFIX_ASSET_ITEM WHERE a1.kernel_asset_id = :asset")
    suspend fun findTokenItemByAsset(asset: String): TokenItem?

    @Query("SELECT kernel_asset_id FROM tokens WHERE kernel_asset_id IN (:kernelIds)")
    suspend fun findExistByKernelAssetId(kernelIds: List<String>): List<String>

    @Query("SELECT asset_id FROM tokens")
    suspend fun findAllTokenIds(): List<String>

    @Query("$PREFIX_ASSET_ITEM WHERE a1.symbol = 'XIN' $POSTFIX_ASSET_ITEM limit 1")
    fun getXIN(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): TokenItem?

    @Query("SELECT * FROM tokens WHERE asset_id = :id")
    fun asset(id: String): LiveData<Token?>

    @Query("SELECT * FROM tokens WHERE asset_id = :id")
    suspend fun simpleAsset(id: String): Token?

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE ae.hidden = 1 AND $NOT_PRIMITIVE_ASSET $POSTFIX_ASSET_ITEM")
    fun hiddenAssetItems(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM $POSTFIX_ASSET_ITEM_NOT_HIDDEN")
    fun assetItemsNotHidden(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM $POSTFIX_ASSET_ITEM_NOT_HIDDEN LIMIT :limit")
    fun walletHomeAssetItemsNotHiddenLimit(
        limit: Int,
        defaultIconUrl: String = Constants.DEFAULT_ICON_URL,
    ): LiveData<List<TokenItem>>

    @Query(
        """
        SELECT
            CAST(COALESCE(SUM(CASE WHEN ae.hidden IS NULL OR ae.hidden = 0 THEN 1 ELSE 0 END), 0) AS INTEGER) AS token_count,
            COALESCE(SUM(CASE WHEN ae.hidden IS NULL OR ae.hidden = 0 THEN CAST(COALESCE(ae.balance, '0') AS REAL) * CAST(COALESCE(a1.price_usd, '0') AS REAL) ELSE 0 END), 0) AS total_usd,
            COALESCE(SUM(CASE WHEN ae.hidden IS NULL OR ae.hidden = 0 THEN CAST(COALESCE(ae.balance, '0') AS REAL) * CAST(COALESCE(a1.price_btc, '0') AS REAL) ELSE 0 END), 0) AS total_btc,
            MAX(CASE WHEN a1.asset_id = :bitcoinAssetId THEN a1.price_usd ELSE NULL END) AS bitcoin_price_usd,
            CAST(COALESCE(SUM(CASE WHEN ae.hidden = 1 THEN 1 ELSE 0 END), 0) AS INTEGER) AS hidden_token_count
        FROM tokens a1
        LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id
        WHERE $NOT_PRIMITIVE_ASSET
        """
    )
    fun walletHomeTokenSummary(
        bitcoinAssetId: String = Constants.ChainId.BITCOIN_CHAIN_ID,
    ): LiveData<WalletHomeTokenSummary>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM $POSTFIX_ASSET_ITEM_NOT_HIDDEN LIMIT 3")
    fun topAssetItemsNotHiddenLimit(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @RawQuery
    fun assetItemsNotHiddenRaw(query: RoomRawQuery): List<TokenItem>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE $NOT_PRIMITIVE_ASSET $POSTFIX_ASSET_ITEM")
    fun assetItems(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE $NOT_PRIMITIVE_ASSET $POSTFIX_ASSET_ITEM")
    suspend fun allAssetItems(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): List<TokenItem>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("""$PREFIX_ASSET_ITEM WHERE $NOT_PRIMITIVE_ASSET AND a1.asset_id IN (:assetIds) $POSTFIX_ASSET_ITEM """)
    fun assetItems(assetIds: List<String>, defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE $NOT_PRIMITIVE_ASSET AND a1.asset_id IN (:ids)")
    suspend fun findTokenItems(ids: List<String>): List<TokenItem>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """$PREFIX_ASSET_ITEM 
        WHERE $NOT_PRIMITIVE_ASSET AND (a1.symbol LIKE '%' || :symbol || '%' $ESCAPE_SUFFIX OR a1.name LIKE '%' || :name || '%' $ESCAPE_SUFFIX)
        ORDER BY 
            a1.symbol = :symbol COLLATE NOCASE OR a1.name = :name COLLATE NOCASE DESC,
            a1.price_usd*ae.balance DESC
        """,
    )
    suspend fun fuzzySearchAssetIgnoreAmount(
        name: String,
        symbol: String,
    ): List<TokenItem>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE a1.asset_id = :id")
    fun assetItem(id: String): LiveData<TokenItem?>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE a1.asset_id = :assetId")
    suspend fun simpleAssetItem(assetId: String): TokenItem?

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE a1.asset_id = :assetId")
    fun assetItemFlow(assetId: String): Flow<TokenItem?>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE a1.chain_id = :chainId AND a1.symbol = :symbol COLLATE NOCASE LIMIT 1")
    fun assetItemFlowByChainAndSymbol(chainId: String, symbol: String): Flow<TokenItem?>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE ae.balance > 0 AND (ae.hidden IS NULL OR NOT ae.hidden) AND $NOT_PRIMITIVE_ASSET $POSTFIX_ASSET_ITEM")
    fun assetItemsWithBalance(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE (ae.hidden IS NULL OR NOT ae.hidden) AND $NOT_PRIMITIVE_ASSET AND a1.asset_id IN (:usdAssetIds) $POSTFIX_ASSET_ITEM")
    fun usdAssetItemsWithBalance(usdAssetIds: List<String>, defaultIconUrl: String = Constants.DEFAULT_ICON_URL): LiveData<List<TokenItem>>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("$PREFIX_ASSET_ITEM WHERE ae.balance > 0 AND (ae.hidden IS NULL OR NOT ae.hidden) AND $NOT_PRIMITIVE_ASSET $POSTFIX_ASSET_ITEM")
    suspend fun findAssetItemsWithBalance(defaultIconUrl: String = Constants.DEFAULT_ICON_URL): List<TokenItem>

    @Query("SELECT a1.symbol, a1.icon_url AS iconUrl, COALESCE(ae.balance,'0') as balance, a1.price_usd AS priceUsd FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id WHERE ae.balance > 0 AND (ae.hidden IS NULL OR ae.hidden = 0) AND $NOT_PRIMITIVE_ASSET ORDER BY COALESCE(ae.balance * a1.price_usd, 0) DESC, COALESCE(cast(ae.balance AS REAL), 0) DESC, cast(a1.price_usd AS REAL) DESC, a1.name ASC")
    suspend fun findUnifiedAssetItem(): List<UnifiedAssetItem>

    @Query("SELECT a1.asset_id, COALESCE(ae.balance,'0') AS balance, a1.price_usd, a1.change_usd FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id WHERE (ae.hidden IS NULL OR ae.hidden = 0) AND $NOT_PRIMITIVE_ASSET")
    suspend fun findVisibleAssetBalances(): List<AssetBalance>

    @Query(
        "SELECT a1.asset_id, a1.kernel_asset_id, COALESCE(ae.balance,'0') AS balance, a1.price_usd, a1.change_usd, ae.hidden " +
            "FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id " +
            "WHERE a1.kernel_asset_id IN (:kernelIds) AND $NOT_PRIMITIVE_ASSET",
    )
    suspend fun findPrivacyAssetMetasByKernelIds(kernelIds: List<String>): List<PrivacyAssetMeta>

    @Query("SELECT asset_id FROM tokens WHERE asset_id = :id")
    fun checkExists(id: String): String?

    @Query("$PREFIX_ASSET_ITEM WHERE a1.asset_id = :assetId")
    suspend fun findAssetItemById(assetId: String): TokenItem?

    @Query("$PREFIX_ASSET_ITEM WHERE a1.collection_hash = :collectionHash")
    suspend fun findAssetItemByCollectionHash(collectionHash: String): TokenItem?

    @Query("SELECT t.asset_id FROM tokens t LEFT JOIN tokens_extra te ON te.asset_id = t.asset_id WHERE te.balance > 0")
    suspend fun findAllAssetIdSuspend(): List<String>

    @Query("$PREFIX_ASSET_ITEM WHERE a1.asset_id IN (:assetIds)")
    suspend fun suspendFindAssetsByIds(assetIds: List<String>): List<TokenItem>

    @Query("UPDATE tokens SET primitive_asset_id = :primitiveAssetId WHERE asset_id = :assetId")
    suspend fun updatePrimitiveAssetId(assetId: String, primitiveAssetId: String?)

    @Update(entity = Token::class)
    suspend fun suspendUpdatePrices(priceAndChanges: List<PriceAndChange>)

    @Update(entity = Token::class)
    suspend fun updateSearchResults(updates: List<TokenSearchUpdate>)

    @Query("SELECT SUM(balance * price_usd) FROM tokens a1 LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id")
    suspend fun findTotalUSDBalance(): Int?

    @Query("SELECT asset_id FROM tokens WHERE chain_id = :chainId AND asset_key = :assetKey COLLATE BINARY LIMIT 1")
    suspend fun findAssetIdByAssetKey(chainId: String, assetKey: String): String?

    @Query("SELECT change_usd FROM tokens WHERE asset_id = :assetId")
    suspend fun findChangeUsdByAssetId(assetId: String): String?

    @Query("SELECT a.* FROM tokens a WHERE a.rowid > :rowId ORDER BY a.rowid ASC LIMIT :limit")
    fun getTokenByLimitAndRowId(
        limit: Int,
        rowId: Long,
    ): List<Token>

    @Query("SELECT rowid FROM tokens WHERE asset_id = :assetId")
    fun getTokenRowId(assetId: String): Long?

    @Query("SELECT count(1) FROM tokens")
    fun countTokens(): Long

    @Query("SELECT count(1) FROM tokens WHERE rowid > :rowId")
    fun countTokens(rowId: Long): Long

    @Query(
        """SELECT a1.* FROM tokens a1 
           LEFT JOIN tokens_extra ae ON ae.asset_id = a1.asset_id 
           WHERE a1.asset_id IN (:usdIds) AND a1.asset_id != :excludeId 
           ORDER BY COALESCE(ae.balance * a1.price_usd, 0) DESC 
           LIMIT 1"""
    )
    suspend fun findTopUsdBalanceAsset(usdIds: List<String>, excludeId: String): Token?
}
