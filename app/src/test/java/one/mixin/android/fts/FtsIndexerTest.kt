package one.mixin.android.fts

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FtsIndexerTest {
    private lateinit var ftsDb: FtsDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ftsDb =
            Room.inMemoryDatabaseBuilder(context, FtsDatabase::class.java)
                .setDriver(AndroidSQLiteDriver())
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        ftsDb.close()
    }

    private fun entry(
        id: String,
        convId: String = "conv-1",
        text: String = "hello secret",
    ) = FtsIndexEntry(
        content = text,
        conversationId = convId,
        messageId = id,
        category = "SIGNAL_TEXT",
        userId = "u1",
        createdAt = 1000L,
    )

    @Test
    fun applyOpBatchEnforcesFifoInsertThenDeleteForRecalledMessage() {
        val ops =
            listOf(
                FtsOp.Insert(scopeVersion = 1L, entry = entry("m-recalled", text = "top secret")),
                FtsOp.Insert(scopeVersion = 1L, entry = entry("m-kept", text = "public hello")),
                FtsOp.DeleteByMessageIds(scopeVersion = 1L, messageIds = listOf("m-recalled")),
            )

        FtsIndexer.applyOpBatch(ftsDb, ops, expectedScopeVersion = 1L)

        assertFalse(ftsDb.messageMetaDao().checkMessageMetaExists("m-recalled"), "Recalled message must not be indexed")
        assertTrue(ftsDb.messageMetaDao().checkMessageMetaExists("m-kept"))
    }

    @Test
    fun applyOpBatchEnforcesFifoConversationDelete() {
        FtsIndexer.applyOpBatch(
            ftsDb,
            listOf(
                FtsOp.Insert(scopeVersion = 1L, entry = entry("m-old", convId = "conv-1")),
                FtsOp.Insert(scopeVersion = 1L, entry = entry("m-other", convId = "conv-2")),
            ),
            expectedScopeVersion = 1L,
        )

        FtsIndexer.applyOpBatch(
            ftsDb,
            listOf(
                FtsOp.Insert(scopeVersion = 1L, entry = entry("m-new", convId = "conv-1")),
                FtsOp.DeleteByConversationId(scopeVersion = 1L, conversationId = "conv-1"),
            ),
            expectedScopeVersion = 1L,
        )

        assertFalse(ftsDb.messageMetaDao().checkMessageMetaExists("m-old"))
        assertFalse(ftsDb.messageMetaDao().checkMessageMetaExists("m-new"))
        assertTrue(ftsDb.messageMetaDao().checkMessageMetaExists("m-other"))
    }

    @Test
    fun applyOpBatchDropsOpsFromStaleAccountScope() {
        val ops =
            listOf(
                FtsOp.Insert(scopeVersion = 1L, entry = entry("m-account-a")),
                FtsOp.Insert(scopeVersion = 2L, entry = entry("m-account-b")),
            )

        FtsIndexer.applyOpBatch(ftsDb, ops, expectedScopeVersion = 2L)

        assertFalse(ftsDb.messageMetaDao().checkMessageMetaExists("m-account-a"), "Stale account op must be dropped")
        assertTrue(ftsDb.messageMetaDao().checkMessageMetaExists("m-account-b"))
    }
}
