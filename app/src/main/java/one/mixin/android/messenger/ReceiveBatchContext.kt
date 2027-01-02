package one.mixin.android.messenger

import one.mixin.android.fts.FtsIndexEntry
import one.mixin.android.vo.ExpiredMessage
import one.mixin.android.vo.Hyperlink
import one.mixin.android.vo.Job
import one.mixin.android.vo.Message
import one.mixin.android.vo.MessageHistory
import one.mixin.android.vo.MessageMention
import one.mixin.android.vo.ParticipantSession
import one.mixin.android.vo.RemoteMessageStatus
import one.mixin.android.vo.Snapshot
import one.mixin.android.vo.TranscriptMessage
import one.mixin.android.vo.safe.SafeSnapshot

data class PendingNotification(
    val message: Message,
    val userMap: Map<String, String>? = null,
    val force: Boolean = false,
    val isSilent: Boolean = false,
)

class ReceiveBatchBuffer {
    val placeholderConversations = LinkedHashMap<String, String>()
    val participantSessions = ArrayList<ParticipantSession>()
    val hyperlinks = ArrayList<Hyperlink>()
    val pendingSnapshotHashesToDelete = ArrayList<String>()
    val snapshots = ArrayList<Snapshot>()
    val pendingSafeSnapshotHashesToDelete = ArrayList<String>()
    val safeSnapshots = ArrayList<SafeSnapshot>()
    val transcriptMessages = ArrayList<TranscriptMessage>()
    val messages = ArrayList<Message>()
    val messagesById = HashMap<String, Message>()
    val remoteStatuses = ArrayList<RemoteMessageStatus>()
    val messageMentions = ArrayList<MessageMention>()
    val expiredMessages = ArrayList<ExpiredMessage>()
    val messageHistories = ArrayList<MessageHistory>()

    val ackJobs = ArrayList<Job>()
    val floodMessageIdsToDelete = ArrayList<String>()
    val processedMessageIds = ArrayList<String>()

    val ftsEntries = ArrayList<FtsIndexEntry>()
    val notifications = ArrayList<PendingNotification>()
    val rxBusEvents = ArrayList<Any>()
    val backgroundActions = ArrayList<() -> Unit>()

    // Metadata cache updates buffered until commitReceiveBatch succeeds
    val pendingConversationStatuses = LinkedHashMap<String, Int>()
    val pendingParticipantSessionKeys = LinkedHashSet<Triple<String, String, String>>()

    fun hasMixinWrites(): Boolean =
        placeholderConversations.isNotEmpty() ||
            participantSessions.isNotEmpty() ||
            hyperlinks.isNotEmpty() ||
            pendingSnapshotHashesToDelete.isNotEmpty() ||
            snapshots.isNotEmpty() ||
            pendingSafeSnapshotHashesToDelete.isNotEmpty() ||
            safeSnapshots.isNotEmpty() ||
            transcriptMessages.isNotEmpty() ||
            messages.isNotEmpty() ||
            remoteStatuses.isNotEmpty() ||
            messageMentions.isNotEmpty() ||
            expiredMessages.isNotEmpty() ||
            messageHistories.isNotEmpty()

    fun hasPendingWrites(): Boolean =
        floodMessageIdsToDelete.isNotEmpty() || ackJobs.isNotEmpty()

    fun hasWork(): Boolean = hasMixinWrites() || hasPendingWrites()

    fun containsBufferedMessage(messageId: String?): Boolean =
        messageId != null && messagesById.containsKey(messageId)

    fun hasPendingParticipantSession(
        conversationId: String,
        userId: String,
        sessionId: String,
    ): Boolean = pendingParticipantSessionKeys.contains(Triple(conversationId, userId, sessionId))

    fun addMessage(message: Message) {
        messages.add(message)
        messagesById[message.messageId] = message
    }

    fun clear() {
        placeholderConversations.clear()
        participantSessions.clear()
        hyperlinks.clear()
        pendingSnapshotHashesToDelete.clear()
        snapshots.clear()
        pendingSafeSnapshotHashesToDelete.clear()
        safeSnapshots.clear()
        transcriptMessages.clear()
        messages.clear()
        messagesById.clear()
        remoteStatuses.clear()
        messageMentions.clear()
        expiredMessages.clear()
        messageHistories.clear()
        ackJobs.clear()
        floodMessageIdsToDelete.clear()
        processedMessageIds.clear()
        ftsEntries.clear()
        notifications.clear()
        rxBusEvents.clear()
        backgroundActions.clear()
        pendingConversationStatuses.clear()
        pendingParticipantSessionKeys.clear()
    }
}

/**
 * Enforces the Signal Protocol cross-database crash-safety commit ordering invariant:
 *
 * 1. Normal messages:
 *    (1) MixinDatabase commit (idempotent messages + history)
 *    -> (2) SignalDatabase commit (ratchet advance / prekey removal)
 *    -> (3) PendingDatabase commit (delete flood_messages + INSERT OR IGNORE ACK jobs)
 *    If Step 1 fails, Signal writes are discarded so ratchet state is never persisted without messages.
 *
 * 2. SIGNAL_KEY (SenderKeyDistributionMessage):
 *    (1) SignalDatabase commit (persist new SenderKey FIRST)
 *    -> (2) MixinDatabase commit (messages_history + metadata)
 *    -> (3) PendingDatabase commit (delete flood_message + READ ACK)
 *    Guarantees a crash can never record messages_history or delete flood_message before SenderKey is durable.
 */
object ReceiveBatchCommitCoordinator {
    fun commitNormalBatch(
        commitMixinDb: () -> Unit,
        commitSignalDb: () -> Unit,
        commitPendingDb: () -> Unit,
        discardSignalDb: () -> Unit,
    ) {
        try {
            commitMixinDb()
        } catch (t: Throwable) {
            discardSignalDb()
            throw t
        }
        commitSignalDb()
        commitPendingDb()
    }

    fun commitSignalKeyBoundary(
        commitSignalDb: () -> Unit,
        commitMixinDb: () -> Unit,
        commitPendingDb: () -> Unit,
        discardSignalDb: () -> Unit,
    ) {
        try {
            commitSignalDb()
        } catch (t: Throwable) {
            discardSignalDb()
            throw t
        }
        commitMixinDb()
        commitPendingDb()
    }
}
