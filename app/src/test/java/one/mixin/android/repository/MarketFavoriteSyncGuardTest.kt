package one.mixin.android.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketFavoriteSyncGuardTest {
    @Test
    fun reconcileSnapshot_appliesCompleteSnapshotWhenNoLocalMutationOccurred() =
        runBlocking {
            val guard = MarketFavoriteSyncGuard()
            val favored = linkedMapOf("bitcoin" to true, "ethereum" to true)
            val snapshotToken = guard.captureSnapshotToken()

            val applied =
                guard.reconcileSnapshot(snapshotToken) {
                    favored.clear()
                    favored["ethereum"] = true
                }

            assertTrue(applied)
            assertEquals(mapOf("ethereum" to true), favored)
        }

    @Test
    fun reconcileSnapshot_skipsStaleResponseAfterLocalUnfavorite() =
        runBlocking {
            val guard = MarketFavoriteSyncGuard()
            val favored = linkedMapOf("bitcoin" to true, "ethereum" to true)
            val staleToken = guard.captureSnapshotToken()

            guard.commitLocalMutation {
                favored["bitcoin"] = false
            }

            val applied =
                guard.reconcileSnapshot(staleToken) {
                    favored.clear()
                    favored["bitcoin"] = true
                    favored["ethereum"] = true
                }

            assertFalse(applied)
            assertEquals(false, favored["bitcoin"])
            assertEquals(true, favored["ethereum"])
        }

    @Test
    fun reconcileSnapshot_skipsStaleResponseAfterLocalFavorite() =
        runBlocking {
            val guard = MarketFavoriteSyncGuard()
            val favored = linkedMapOf("ethereum" to true)
            val staleToken = guard.captureSnapshotToken()

            guard.commitLocalMutation {
                favored["solana"] = true
            }

            val applied =
                guard.reconcileSnapshot(staleToken) {
                    favored.clear()
                    favored["ethereum"] = true
                }

            assertFalse(applied)
            assertEquals(true, favored["ethereum"])
            assertEquals(true, favored["solana"])
        }

    @Test
    fun reconcileSnapshot_skipsInFlightSnapshotAfterSessionInvalidation() =
        runBlocking {
            val guard = MarketFavoriteSyncGuard()
            val snapshotToken = guard.captureSnapshotToken()
            var appliedCount = 0

            guard.invalidate()

            val applied =
                guard.reconcileSnapshot(snapshotToken) {
                    appliedCount += 1
                }

            assertFalse(applied)
            assertEquals(0, appliedCount)
        }

    @Test
    fun commitLocalMutation_waitsForInFlightSnapshotAndWinsFinalState() =
        runBlocking {
            val guard = MarketFavoriteSyncGuard()
            val favored = linkedMapOf("bitcoin" to true)
            val snapshotEntered = CompletableDeferred<Unit>()
            val allowSnapshotFinish = CompletableDeferred<Unit>()
            val snapshotToken = guard.captureSnapshotToken()

            val snapshotJob =
                async {
                    guard.reconcileSnapshot(snapshotToken) {
                        snapshotEntered.complete(Unit)
                        allowSnapshotFinish.await()
                        favored.clear()
                        favored["bitcoin"] = true
                    }
                }

            snapshotEntered.await()
            val unfavoriteJob =
                async {
                    guard.commitLocalMutation {
                        favored["bitcoin"] = false
                    }
                }

            allowSnapshotFinish.complete(Unit)
            assertTrue(snapshotJob.await())
            unfavoriteJob.await()
            assertEquals(false, favored["bitcoin"])
        }
}
