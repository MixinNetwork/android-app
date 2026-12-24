package one.mixin.android.ui.wallet

import androidx.room3.RoomRawQuery
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.tip.wc.SortOrder
import one.mixin.android.util.GsonHelper
import one.mixin.android.vo.Address
import one.mixin.android.vo.AddressItem
import one.mixin.android.vo.Recipient
import one.mixin.android.vo.UserItem
import one.mixin.android.vo.displayAddress
import one.mixin.android.vo.safe.RawTransactionType
import one.mixin.android.vo.safe.SafeSnapshotType
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.vo.safe.formatDestination
import org.threeten.bp.Instant
import org.threeten.bp.ZoneId
import org.threeten.bp.format.DateTimeFormatter

class FilterParams(
    var order: SortOrder = SortOrder.Recent,
    var type: SnapshotType = SnapshotType.all,
    var tokenItems: List<TokenItem>? = null,
    var recipients: List<Recipient>? = null,
    var startTime: Long? = null,
    var endTime: Long? = null,
    var address: Address? = null,
) {
    override fun toString(): String {
        return "order:${order.name} type:${type.name} tokens:${tokenItems?.map { it.symbol }} users${recipients?.map { it }} startTime:${startTime?.let { Instant.ofEpochMilli(it) } ?: ""} endTime:${endTime?.let { Instant.ofEpochMilli(it + 24 * 60 * 60 * 1000) } ?: ""}"
    }

    val selectTime: String?
        get() {
            if (startTime == null || endTime == null) return null
            else {
                val formatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
                    .withZone(ZoneId.systemDefault())
                val start = Instant.ofEpochMilli(startTime!!).atZone(ZoneId.systemDefault()).toLocalDate()
                val end = Instant.ofEpochMilli(endTime!!).atZone(ZoneId.systemDefault()).toLocalDate()
                return "${formatter.format(start)} - ${formatter.format(end)}"
            }
        }

    val typeTitle: Int
        get() {
            return when (type) {
                SnapshotType.all -> R.string.All
                SnapshotType.withdrawal -> R.string.Withdrawal
                SnapshotType.deposit -> R.string.Deposit
                SnapshotType.snapshot -> R.string.Transfer
                SnapshotType.pending -> R.string.Pending
            }
        }

    fun buildQuery(limit: Int? = null): RoomRawQuery {
        val filters = mutableListOf<String>()
        val addressArgs = mutableListOf<String>()

        address?.let {
            filters.add("t.chain_id = '${it.chainId.replace("'", "''")}'")
            filters.add(privacyAddressEndpointPredicate(it.chainId, it.destination, it.tag, addressArgs))
        }

        if (type != SnapshotType.all) {
            when(type){
                SnapshotType.snapshot -> {
                    filters.add("(s.deposit IS NULL OR s.deposit = 'null')")
                    filters.add("(s.withdrawal IS NULL OR s.withdrawal = 'null')")
                }

                SnapshotType.deposit -> {
                    filters.add("s.deposit IS NOT NULL")
                    filters.add("s.deposit != 'null'")
                }

                SnapshotType.pending -> {
                    filters.add("s.type == 'pending'")
                }

                SnapshotType.withdrawal -> {
                    filters.add("s.withdrawal IS NOT NULL")
                    filters.add("s.withdrawal != 'null'")
                }
                else->{}
            }
        }

        tokenItems?.let {
            if (it.isNotEmpty()) {
                val tokenIds = it.joinToString(", ") { token -> "'${token.assetId}'" }
                filters.add("s.asset_id IN ($tokenIds)")
            }
        }

        recipients?.let { list ->
            val users = list.mapNotNull { item ->
                item as? UserItem
            }
            val userSql = if (users.isNotEmpty()) {
                users.joinToString(", ") { user -> "'${user.id}'" }.let {userIds->
                    "s.opponent_id IN ($userIds)"
                }
            } else {
                null
            }

            val addresses = list.mapNotNull { item ->
                item as? AddressItem
            }
            val addressSql = if (addresses.isNotEmpty()) {
                addresses.joinToString(" OR ") { item ->
                    if (item.chainId.isNotBlank()) {
                        val chainIdSql = item.chainId.replace("'", "''")
                        "(t.chain_id = '$chainIdSql' AND ${privacyAddressEndpointPredicate(item.chainId, item.destination, item.tag, addressArgs)})"
                    } else {
                        val address = item.displayAddress()
                            .replace("\\", "\\\\")
                            .replace("%", "\\%")
                            .replace("_", "\\_")
                        val pattern = "%$address%"
                        addressArgs.add(pattern)
                        addressArgs.add(pattern)
                        "(s.withdrawal LIKE ? ESCAPE '\\' OR s.deposit LIKE ? ESCAPE '\\')"
                    }
                }
            } else {
                null
            }
            if (userSql != null && addressSql != null) {
                filters.add("($userSql OR $addressSql)")
            } else if (userSql != null) {
                filters.add("($userSql)")
            } else if (addressSql != null) {
                filters.add("($addressSql)")
            } else {
                // do nothing
            }
        }

        startTime?.let {
            filters.add("s.created_at >= '${Instant.ofEpochMilli(it)}'")
        }

        endTime?.let {
            filters.add("s.created_at <= '${Instant.ofEpochMilli(it + 24 * 60 * 60 * 1000)}'")
        }
        val whereSql = if (filters.isEmpty()) {
            ""
        } else {
            "WHERE ${filters.joinToString(" AND ")}"
        }

        var orderSql = when (order) {
            SortOrder.Recent -> "ORDER BY s.created_at DESC"
            SortOrder.Oldest -> "ORDER BY s.created_at ASC"
            SortOrder.Value -> "ORDER BY abs(s.amount * t.price_usd) DESC"
            SortOrder.Amount -> "ORDER BY abs(s.amount) DESC"
            else -> ""
        }
        if (address != null || recipients?.any { it is AddressItem } == true) {
            orderSql += when (order) {
                SortOrder.Recent -> ", s.snapshot_id DESC"
                SortOrder.Oldest -> ", s.snapshot_id ASC"
                SortOrder.Value, SortOrder.Amount -> ", s.created_at DESC, s.snapshot_id DESC"
                else -> "ORDER BY s.created_at DESC, s.snapshot_id DESC"
            }
        }
        limit?.let {
            require(it >= 0)
            orderSql += " LIMIT $it"
        }

        val query = WalletFilterQueryGenerated.snapshots(whereSql, orderSql)
        return RoomRawQuery(query.sql) { statement ->
            addressArgs.forEachIndexed { index, address ->
                statement.bindText(index + 1, address)
            }
        }
    }
}

private fun privacyAddressEndpointPredicate(
    chainId: String,
    destination: String,
    tag: String?,
    bindArgs: MutableList<String>,
): String {
    val depositMatch = jsonAddressPredicate(chainId, destination, tag, "s.deposit", "sender")
    val snapshotWithdrawalMatch = jsonAddressPredicate(chainId, destination, tag, "s.withdrawal", "receiver")
    val rawWithdrawalMatch = plainAddressPredicate(chainId, destination, tag, "r.receiver_id", bindArgs)
    val localWithdrawalType = SafeSnapshotType.withdrawal.name
    val rawWithdrawalType = RawTransactionType.WITHDRAWAL.value
    val withdrawalMatch =
        "((s.type != '$localWithdrawalType' AND $snapshotWithdrawalMatch) OR " +
            "(s.type = '$localWithdrawalType' AND (" +
            "EXISTS (SELECT 1 FROM raw_transactions r WHERE r.request_id = s.trace_id AND r.type = $rawWithdrawalType AND $rawWithdrawalMatch) OR " +
            "(NOT EXISTS (SELECT 1 FROM raw_transactions r WHERE r.request_id = s.trace_id AND r.type = $rawWithdrawalType) AND $snapshotWithdrawalMatch)" +
            ")))"
    return "($depositMatch OR $withdrawalMatch)"
}

internal fun plainAddressPredicate(
    chainId: String,
    destination: String,
    tag: String?,
    column: String,
    bindArgs: MutableList<String>,
): String {
    val ignoreCase = chainId in Constants.Web3EvmChainIds
    if (!ignoreCase) {
        bindArgs.add(formatDestination(destination, tag))
        return "$column = ? COLLATE BINARY"
    }
    if (tag.isNullOrEmpty()) {
        bindArgs.add(destination)
        return "$column = ? COLLATE NOCASE"
    }
    val tagSuffix = ":$tag"
    bindArgs.add(destination)
    bindArgs.add(tagSuffix)
    bindArgs.add(destination)
    bindArgs.add(destination)
    bindArgs.add(destination)
    bindArgs.add(tagSuffix)
    return "(length($column) = length(?) + length(?) AND " +
        "substr($column, 1, length(?)) = ? COLLATE NOCASE AND " +
        "substr($column, length(?) + 1) = ? COLLATE BINARY)"
}

internal fun jsonAddressPredicate(
    chainId: String,
    destination: String,
    tag: String?,
    column: String,
    field: String,
): String {
    val ignoreCase = chainId in Constants.Web3EvmChainIds
    val marker = "\"$field\":"
    if (tag.isNullOrEmpty()) {
        val needle = (marker + GsonHelper.customGson.toJson(destination)).replace("'", "''")
        return if (ignoreCase) {
            "instr(lower($column), lower('$needle')) > 0"
        } else {
            "instr($column, '$needle') > 0"
        }
    }
    if (!ignoreCase) {
        val fullAddress = formatDestination(destination, tag)
        val needle = (marker + GsonHelper.customGson.toJson(fullAddress)).replace("'", "''")
        return "instr($column, '$needle') > 0"
    }

    // Privacy converters have one endpoint; only its destination may ignore ASCII case.
    val destinationJson = GsonHelper.customGson.toJson(destination).dropLast(1).replace("'", "''")
    val tagJson = GsonHelper.customGson.toJson(":$tag").drop(1).replace("'", "''")
    val start = "instr($column, '$marker') + ${marker.length}"
    return "(instr($column, '$marker') > 0 AND " +
        "substr($column, $start, length('$destinationJson')) = '$destinationJson' COLLATE NOCASE AND " +
        "substr($column, $start + length('$destinationJson'), length('$tagJson')) = '$tagJson' COLLATE BINARY)"
}
