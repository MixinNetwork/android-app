package one.mixin.android.db.pending

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.ArrayMap
import androidx.room3.Database
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.livedata.LiveDataDaoReturnTypeConverter
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import one.mixin.android.Constants.DataBase.PENDING_DB_NAME
import one.mixin.android.db.FloodMessageDao
import one.mixin.android.db.JobDao
import one.mixin.android.db.datasource.RoomDatabaseCompat
import one.mixin.android.db.datasource.execSQL
import one.mixin.android.db.datasource.insert
import one.mixin.android.db.insertNoReplace
import one.mixin.android.db.runInTransaction
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.database.dbDir
import one.mixin.android.util.debug.getContent
import one.mixin.android.vo.FloodMessage
import one.mixin.android.vo.Job
import one.mixin.android.vo.MessageMedia
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job as CoroutineJob

@Database(
    entities = [
        (FloodMessage::class),
        (PendingMessage::class),
        (Job::class),
    ],
    version = 1,
)
@DaoReturnTypeConverters(LiveDataDaoReturnTypeConverter::class)
abstract class PendingDatabaseImp : RoomDatabase(), PendingDatabase {
    abstract override fun floodMessageDao(): FloodMessageDao

    abstract override fun pendingMessageDao(): PendingMessageDao

    abstract override fun jobDao(): JobDao

    companion object {
        private var INSTANCE: PendingDatabaseImp? = null

        private val lock = Any()
        private var currentIdentityNumber: String? = null

        fun getDatabase(
            context: Context,
            floodMessageDao: FloodMessageDao,
            jobDao: JobDao,
            identityNumber: String,
        ): PendingDatabaseImp {
            val scopedIdentity = identityNumber.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("identityNumber is required for PendingDatabase")
            synchronized(lock) {
                if (INSTANCE != null && currentIdentityNumber != scopedIdentity) {
                    INSTANCE?.close()
                    INSTANCE = null
                }
                if (INSTANCE == null) {
                    val dbPath = File(dbDir(context, scopedIdentity), PENDING_DB_NAME).absolutePath
                    val builder =
                        Room.databaseBuilder(
                            context,
                            PendingDatabaseImp::class.java,
                            dbPath,
                        ).setDriver(AndroidSQLiteDriver())
                            .addCallback(
                            object : Callback() {
                                override suspend fun onOpen(connection: SQLiteConnection) {
                                    super.onOpen(connection)
                                    connection.execSQL("PRAGMA synchronous = NORMAL")
                                    connection.execSQL("PRAGMA busy_timeout = 5000")
                                    connection.execSQL("PRAGMA temp_store = MEMORY")
                                    connection.execSQL("PRAGMA cache_size = -8000")
                                }

                                override suspend fun onCreate(connection: SQLiteConnection) {
                                    while (true) {
                                        val list = floodMessageDao.limit100()
                                        list.forEach { msg ->
                                            val values = ContentValues()
                                            values.put("message_id", msg.messageId)
                                            values.put("data", msg.data)
                                            values.put("created_at", msg.createdAt)
                                            connection.insert("flood_messages", SQLiteDatabase.CONFLICT_REPLACE, values)
                                        }
                                        floodMessageDao.deleteList(list)
                                        if (list.size < 100) {
                                            break
                                        }
                                    }
                                    while (true) {
                                        val list = jobDao.limit100()
                                        list.forEach { job ->
                                            val values = ContentValues()
                                            values.put("job_id", job.jobId)
                                            values.put("action", job.action)
                                            values.put("created_at", job.createdAt)
                                            values.put("order_id", job.orderId)
                                            values.put("user_id", job.userId)
                                            values.put("priority", job.priority)
                                            values.put("blaze_message", job.blazeMessage)
                                            values.put("conversation_id", job.conversationId)
                                            values.put("resend_message_id", job.resendMessageId)
                                            values.put("run_count", job.runCount)
                                            connection.insert("jobs", SQLiteDatabase.CONFLICT_REPLACE, values)
                                        }
                                        jobDao.deleteList(list)
                                        if (list.size < 100) {
                                            break
                                        }
                                    }
                                }
                            },
                        )
                    val database = builder.build()
                    INSTANCE = database
                    currentIdentityNumber = scopedIdentity
                }
            }
            return INSTANCE as PendingDatabaseImp
        }

        fun query(query: String): String? {
            val start = System.currentTimeMillis()
            var cursor: Cursor? = null
            try {
                val database = INSTANCE ?: return null
                cursor =
                    RoomDatabaseCompat.query(database, query)
                cursor.moveToFirst()
                val result = ArrayList<ArrayMap<String, String>>()
                do {
                    val map = ArrayMap<String, String>()
                    for (i in 0 until cursor.columnCount) {
                        map[cursor.getColumnName(i)] = cursor.getContent(i)
                    }
                    result.add(map)
                } while (cursor.moveToNext())
                return "${GsonHelper.customGson.toJson(result)} ${System.currentTimeMillis() - start}ms"
            } catch (e: Exception) {
                return e.message
            } finally {
                cursor?.close()
            }
        }
    }

    override suspend fun getPendingMessages(limit: Int) = pendingMessageDao().getMessages(limit)

    override fun deletePendingMessageByIds(ids: List<String>) {
        pendingMessageDao().deleteByIds(ids)
    }

    override fun getLastBlazeMessageCreatedAt(): String? = floodMessageDao().getLastBlazeMessageCreatedAt()

    override fun insertJob(job: Job) = jobDao().insertNoReplace(job)

    override suspend fun findFloodMessages(limit: Int) = floodMessageDao().findFloodMessages(limit)

    override suspend fun findMessageIdsLimit10() = floodMessageDao().findMessageIdsLimit10()

    override suspend fun findMaxLengthMessageId(ids: List<String>) = floodMessageDao().findMaxLengthMessageId(ids)

    override suspend fun deleteFloodMessageById(id: String) = floodMessageDao().deleteFloodMessageById(id)

    override suspend fun deleteEmptyMessages() = floodMessageDao().deleteEmptyMessages()

    override fun insertFloodMessage(floodMessage: FloodMessage) = floodMessageDao().insert(floodMessage)

    override fun insertFloodMessages(floodMessages: List<FloodMessage>) {
        if (floodMessages.isEmpty()) return
        floodMessageDao().insertList(floodMessages)
    }

    override fun deleteFloodMessage(floodMessage: FloodMessage) = floodMessageDao().delete(floodMessage)

    override fun deleteFloodMessagesAndInsertJobs(
        floodMessageIds: List<String>,
        jobs: List<Job>,
    ) {
        if (floodMessageIds.isEmpty() && jobs.isEmpty()) return
        runInTransaction {
            if (floodMessageIds.isNotEmpty()) {
                floodMessageIds.chunked(500).forEach { chunk ->
                    floodMessageDao().deleteByIds(chunk)
                }
            }
            if (jobs.isNotEmpty()) {
                jobDao().insertIgnoreList(jobs.distinctBy { it.jobId })
            }
        }
    }

    override fun runInPendingTransaction(block: () -> Unit) {
        runInTransaction(block)
    }

    override fun observeInvalidation(
        scope: CoroutineScope,
        tableName: String,
        onInvalidated: () -> Unit,
    ): CoroutineJob = RoomDatabaseCompat.observeInvalidation(scope, this, tableName) { onInvalidated() }

    override fun insertJobs(jobs: List<Job>) {
        jobDao().insertList(jobs)
    }

    override fun deletePendingMessageById(messageId: String) {
        pendingMessageDao().deleteById(messageId)
    }

    override fun findMessageMediaById(messageId: String): MessageMedia? {
        return pendingMessageDao().findMessageMediaById(messageId)
    }

    override fun close() {
        super.close()
        synchronized(lock) {
            INSTANCE = null
            currentIdentityNumber = null
        }
    }
}
