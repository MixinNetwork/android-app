package one.mixin.android.repository

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.SQLiteConnection
import com.google.gson.JsonParser
import one.mixin.android.Constants
import one.mixin.android.vo.WalletCategory
import one.mixin.android.vo.safe.OutputState
import one.mixin.android.vo.safe.RawTransactionType
import one.mixin.android.vo.safe.SafeSnapshotType
import org.threeten.bp.Instant
import org.threeten.bp.OffsetDateTime
import org.threeten.bp.ZoneOffset
import org.threeten.bp.format.DateTimeFormatter
import timber.log.Timber
import java.io.File
import java.util.Locale

private val ADDRESS_LAST_USED_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSSS'Z'", Locale.US)
        .withZone(ZoneOffset.UTC)

internal fun parseAddressLastUsedAt(value: String?): Instant? =
    value?.takeIf { it.isNotBlank() }?.let {
        runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull()
    }

internal fun formatAddressLastUsedAt(instant: Instant): String =
    ADDRESS_LAST_USED_FORMATTER.format(instant)

internal fun normalizeAddressLastUsedAt(value: String): String =
    parseAddressLastUsedAt(value)?.let(::formatAddressLastUsedAt) ?: value

internal data class AddressMatchKey(
    val chainId: String,
    val destination: String,
    val tag: String,
) {
    companion object {
        fun create(
            chainId: String,
            destination: String,
            tag: String?,
        ): AddressMatchKey {
            val normalizedDestination = if (chainId in Constants.Web3EvmChainIds) {
                destination.lowercase(Locale.US)
            } else {
                destination
            }
            return AddressMatchKey(chainId, normalizedDestination, tag.orEmpty())
        }

        fun matching(
            chainId: String,
            receiver: String,
            keys: Set<AddressMatchKey>,
        ): AddressMatchKey? {
            // A colon can belong to the destination or tag. Prefer an exact untagged address match.
            val exact = create(chainId, receiver, "")
            if (exact in keys) {
                return exact
            }
            var separator = receiver.indexOf(':')
            while (separator >= 0) {
                val tag = receiver.substring(separator + 1)
                if (tag.isNotEmpty()) {
                    val candidate = create(chainId, receiver.substring(0, separator), tag)
                    if (candidate in keys) {
                        return candidate
                    }
                }
                separator = receiver.indexOf(':', separator + 1)
            }
            return null
        }
    }
}

private data class BackfillAddressRow(
    val addressId: String,
    val matchKey: AddressMatchKey,
)

// One-time v73 -> v74 migration backfill from privacy withdrawals and non-watch Web3 transfer history.
internal fun backfillAddressLastUsedAt(connection: SQLiteConnection) {
    val addresses = mutableListOf<BackfillAddressRow>()
    connection.prepare("SELECT address_id, chain_id, destination, COALESCE(tag, '') FROM addresses").use { stmt ->
        while (stmt.step()) {
            addresses.add(
                BackfillAddressRow(
                    addressId = stmt.getText(0),
                    matchKey = AddressMatchKey.create(stmt.getText(1), stmt.getText(2), stmt.getText(3)),
                ),
            )
        }
    }
    if (addresses.isEmpty()) {
        return
    }

    val addressKeys = addresses.mapTo(HashSet()) { it.matchKey }
    val latest = HashMap<AddressMatchKey, Instant>()

    backfillFromSafeSnapshots(connection, addressKeys, latest)

    val untaggedKeys = addresses
        .filter { it.matchKey.tag.isEmpty() }
        .mapTo(HashSet()) { it.matchKey }
    if (untaggedKeys.isNotEmpty()) {
        val mainDbPath = findMainDatabasePath(connection)
        if (!mainDbPath.isNullOrBlank()) {
            val web3DbFile = File(File(mainDbPath).parentFile, Constants.DataBase.WEB3_DB_NAME)
            if (web3DbFile.isFile) {
                try {
                    backfillFromWeb3Database(web3DbFile, untaggedKeys, latest)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to backfill address last_used_at from web3.db")
                }
            }
        }
    }

    if (latest.isEmpty()) {
        return
    }

    connection.prepare("UPDATE addresses SET last_used_at = ? WHERE address_id = ?").use { stmt ->
        for (address in addresses) {
            val instant = latest[address.matchKey] ?: continue
            stmt.reset()
            stmt.clearBindings()
            stmt.bindText(1, formatAddressLastUsedAt(instant))
            stmt.bindText(2, address.addressId)
            stmt.step()
        }
    }
}

private fun backfillFromSafeSnapshots(
    connection: SQLiteConnection,
    addressKeys: Set<AddressMatchKey>,
    latest: MutableMap<AddressMatchKey, Instant>,
) {
    // Local withdrawals store the full receiver (including tag) in the signed raw transaction.
    val sql = """
        SELECT t.chain_id, s.created_at, s.type, s.withdrawal, r.receiver_id
        FROM safe_snapshots s
            INNER JOIN tokens t ON t.asset_id = s.asset_id
            LEFT JOIN raw_transactions r ON s.type = '${SafeSnapshotType.withdrawal.name}'
                AND r.request_id = s.trace_id
                AND r.type = ${RawTransactionType.WITHDRAWAL.value}
                AND r.state = '${OutputState.signed.name}'
        WHERE s.withdrawal IS NOT NULL
            AND s.withdrawal != 'null'
            AND s.type IN ('${SafeSnapshotType.snapshot.name}', 'transaction', '${SafeSnapshotType.withdrawal.name}')
    """.trimIndent()
    connection.prepare(sql).use { stmt ->
        while (stmt.step()) {
            val chainId = stmt.getText(0)
            val createdAt = stmt.getText(1)
            val type = stmt.getText(2)
            val receiver = if (type == SafeSnapshotType.withdrawal.name) {
                if (stmt.isNull(4)) null else stmt.getText(4)
            } else {
                if (stmt.isNull(3)) null else parseWithdrawalReceiver(stmt.getText(3))
            }
            if (receiver.isNullOrEmpty()) continue
            val key = AddressMatchKey.matching(chainId, receiver, addressKeys) ?: continue
            val instant = parseAddressLastUsedAt(createdAt) ?: continue
            updateLatest(latest, key, instant)
        }
    }
}

private fun backfillFromWeb3Database(
    web3DbFile: File,
    untaggedKeys: Set<AddressMatchKey>,
    latest: MutableMap<AddressMatchKey, Instant>,
) {
    val evmChainIdsSql = Constants.Web3EvmChainIds.joinToString(", ") { "'$it'" }
    val sql = """
        SELECT t.chain_id, t.receivers, t.transaction_at
        FROM transactions t
        WHERE t.transaction_type = 'transfer_out'
            AND t.status = 'success'
            AND t.receivers IS NOT NULL
            AND EXISTS (
                SELECT 1
                FROM addresses a
                    INNER JOIN wallets w ON w.wallet_id = a.wallet_id
                WHERE w.category <> '${WalletCategory.WATCH_ADDRESS.value}'
                    AND (
                        a.chain_id = t.chain_id
                        OR (t.chain_id IN ($evmChainIdsSql) AND a.chain_id IN ($evmChainIdsSql))
                    )
                    AND (
                        (t.chain_id IN ($evmChainIdsSql) AND a.destination = t.address COLLATE NOCASE)
                        OR (t.chain_id NOT IN ($evmChainIdsSql) AND a.destination = t.address COLLATE BINARY)
                    )
            )
    """.trimIndent()
    SQLiteDatabase.openDatabase(web3DbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { web3Db ->
        web3Db.rawQuery(sql, null).use { cursor ->
            while (cursor.moveToNext()) {
                val chainId = cursor.getString(0) ?: continue
                val receiversJson = cursor.getString(1) ?: continue
                val transactionAt = cursor.getString(2) ?: continue
                val instant = parseAddressLastUsedAt(transactionAt) ?: continue
                for (destination in parseWeb3ReceiverDestinations(receiversJson)) {
                    val key = AddressMatchKey.create(chainId, destination, "")
                    if (key in untaggedKeys) {
                        updateLatest(latest, key, instant)
                    }
                }
            }
        }
    }
}

private fun findMainDatabasePath(connection: SQLiteConnection): String? {
    connection.prepare("PRAGMA database_list").use { stmt ->
        while (stmt.step()) {
            if (!stmt.isNull(1) && stmt.getText(1) == "main") {
                return if (stmt.isNull(2)) null else stmt.getText(2)
            }
        }
    }
    return null
}

private fun parseWithdrawalReceiver(withdrawalJson: String): String? =
    runCatching {
        val element = JsonParser.parseString(withdrawalJson)
        if (!element.isJsonObject) return null
        element.asJsonObject.get("receiver")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
    }.getOrNull()

private fun parseWeb3ReceiverDestinations(receiversJson: String): List<String> =
    runCatching {
        val element = JsonParser.parseString(receiversJson)
        if (!element.isJsonArray) return emptyList()
        buildList {
            for (item in element.asJsonArray) {
                if (!item.isJsonObject) continue
                val to = item.asJsonObject.get("to")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                if (!to.isNullOrEmpty()) {
                    add(to)
                }
            }
        }
    }.getOrDefault(emptyList())

private fun updateLatest(
    latest: MutableMap<AddressMatchKey, Instant>,
    key: AddressMatchKey,
    instant: Instant,
) {
    val existing = latest[key]
    if (existing == null || instant.isAfter(existing)) {
        latest[key] = instant
    }
}
