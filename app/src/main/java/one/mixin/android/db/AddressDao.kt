package one.mixin.android.db

import androidx.lifecycle.LiveData
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow
import one.mixin.android.Constants
import one.mixin.android.repository.normalizeAddressLastUsedAt
import one.mixin.android.vo.Address
import one.mixin.android.vo.AddressItem

@Dao
interface AddressDao : BaseDao<Address> {
    @Query("SELECT * FROM addresses WHERE chain_id = :id ORDER BY last_used_at DESC, updated_at DESC")
    fun addresses(id: String): LiveData<List<Address>>

    @Query("SELECT * FROM addresses WHERE chain_id = :id ORDER BY last_used_at DESC, updated_at DESC")
    fun addressesFlow(id: String): Flow<List<Address>>

    @Query("SELECT * FROM addresses ORDER BY last_used_at DESC, updated_at DESC")
    fun allAddressesFlow(): Flow<List<Address>>

    @Query("SELECT a.address_id, a.chain_id, COALESCE(t.icon_url, ch.icon_url) AS icon_url, COALESCE(c.icon_url, ch.icon_url) AS chain_icon_url, a.label, a.destination, a.tag FROM addresses a LEFT JOIN tokens t ON t.asset_id = a.asset_id LEFT JOIN tokens c ON c.asset_id = t.chain_id LEFT JOIN chains ch ON ch.chain_id = a.chain_id ORDER BY a.last_used_at DESC, a.updated_at DESC")
    fun allAddresses(): LiveData<List<AddressItem>>

    @Query("SELECT * FROM addresses WHERE chain_id = :chainId ORDER BY updated_at DESC")
    fun getAddressByChainId(chainId: String): Address?

    @Query("DELETE FROM addresses WHERE address_id = :addressId")
    suspend fun deleteById(addressId: String)

    @Query("DELETE FROM addresses")
    fun deleteAll()

    @Query("SELECT * FROM addresses WHERE address_id = :addressId")
    fun observeById(addressId: String): LiveData<Address?>

    @Query("SELECT * FROM addresses WHERE address_id = :addressId AND chain_id = :chainId")
    suspend fun findAddressById(
        addressId: String,
        chainId: String,
    ): Address?

    @Query(
        "SELECT label FROM addresses WHERE COALESCE(tag, '') = :tag COLLATE BINARY " +
            "AND (destination = :destination COLLATE BINARY OR (chain_id IN (:evmChainIds) AND destination = :destination COLLATE NOCASE)) " +
            "ORDER BY last_used_at DESC, updated_at DESC LIMIT 1",
    )
    fun findAddressByDestination(
        destination: String,
        tag: String,
        evmChainIds: List<String> = Constants.Web3EvmChainIds,
    ): String?

    @Query(
        "SELECT label FROM addresses WHERE chain_id = :chainId AND COALESCE(tag, '') = :tag COLLATE BINARY " +
            "AND (destination = :destination COLLATE BINARY OR (:ignoreCase AND destination = :destination COLLATE NOCASE)) " +
            "ORDER BY last_used_at DESC, updated_at DESC LIMIT 1",
    )
    fun findAddressByDestination(
        destination: String,
        tag: String,
        chainId: String,
        ignoreCase: Boolean = chainId in Constants.Web3EvmChainIds,
    ): String?

    @Query("SELECT * FROM addresses WHERE destination = :destination AND chain_id = :chainId")
    suspend fun matchAddress(destination: String, chainId: String): Address?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(address: Address): Long

    @Query(
        "UPDATE addresses SET type = :type, asset_id = :assetId, chain_id = :chainId, destination = :destination, " +
            "label = :label, updated_at = :updatedAt, tag = :tag, dust = :dust, " +
            "last_used_at = CASE WHEN chain_id = :chainId AND COALESCE(tag, '') = COALESCE(:tag, '') " +
            "AND (destination = :destination OR (:ignoreCase AND destination = :destination COLLATE NOCASE)) " +
            "THEN last_used_at ELSE NULL END " +
            "WHERE address_id = :addressId",
    )
    suspend fun updateKeepingLastUsed(
        addressId: String,
        type: String,
        assetId: String,
        chainId: String,
        destination: String,
        label: String,
        updatedAt: String,
        tag: String?,
        dust: String?,
        ignoreCase: Boolean,
    ): Int

    // A label or dust change keeps the local date. A different recipient starts unused.
    @Transaction
    suspend fun insertKeepingLastUsed(addresses: List<Address>) {
        for (address in addresses) {
            val updated = updateKeepingLastUsed(
                addressId = address.addressId,
                type = address.type,
                assetId = address.assetId,
                chainId = address.chainId,
                destination = address.destination,
                label = address.label,
                updatedAt = address.updatedAt,
                tag = address.tag,
                dust = address.dust,
                ignoreCase = address.chainId in Constants.Web3EvmChainIds,
            )
            if (updated == 0) {
                insertIgnore(address.copy(lastUsedAt = null))
            }
        }
    }

    // Only increases, matches EVM destinations case-insensitively and tags exactly.
    suspend fun markUsed(
        chainId: String,
        destination: String,
        tag: String,
        ignoreCase: Boolean,
        usedAt: String,
    ) {
        updateLastUsedByDestination(
            chainId = chainId,
            destination = destination,
            tag = tag,
            ignoreCase = ignoreCase,
            usedAt = normalizeAddressLastUsedAt(usedAt),
        )
    }

    @Query(
        "UPDATE addresses SET last_used_at = :usedAt WHERE chain_id = :chainId AND COALESCE(tag, '') = :tag " +
            "AND (destination = :destination OR (:ignoreCase AND destination = :destination COLLATE NOCASE)) " +
            "AND (last_used_at IS NULL OR last_used_at < :usedAt)",
    )
    suspend fun updateLastUsedByDestination(
        chainId: String,
        destination: String,
        tag: String,
        ignoreCase: Boolean,
        usedAt: String,
    )
}
