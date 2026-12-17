package one.mixin.android.api.referral

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class PendingReferralStorePostSignUpTest {
    private val context: Context = InMemoryPrefsContext()
    private val signUpAt = 1_000_000L
    private val minute = 60L * 1000

    @Before
    fun setUp() {
        PendingReferralStore.clear(context)
    }

    @Test
    fun get_returnsCodeWithoutSignUpMarkerWithinSevenDays() {
        PendingReferralStore.save(context, "crmlsv", signUpAt)
        assertEquals("CRMLSV", PendingReferralStore.get(context, signUpAt + 2 * 24 * 60 * minute))
    }

    @Test
    fun get_returnsNullAndClearsFlowWhenPendingCodeExpired() {
        val expiredAt = signUpAt + 7L * 24 * 60 * minute + minute
        PendingReferralStore.save(context, "oldcod", signUpAt)
        assertNull(PendingReferralStore.get(context, expiredAt))
        assertNull(PendingReferralStore.pendingCodeFlow.value)

        PendingReferralStore.save(context, "fresh1", expiredAt + minute)
        assertEquals("FRESH1", PendingReferralStore.get(context, expiredAt + minute))
    }

    @Test
    fun clear_removesPendingCode() {
        PendingReferralStore.save(context, "crmlsv", signUpAt)
        PendingReferralStore.clear(context)
        assertNull(PendingReferralStore.get(context, signUpAt))
        assertNull(PendingReferralStore.pendingCodeFlow.value)
    }

    @Test
    fun invitedUserHasNoCodeToShowAndCachedCodeIsCleared() {
        PendingReferralStore.save(context, "first1")

        assertNull(PendingReferralStore.getAfterInvitedCheck(context, true))
        assertNull(PendingReferralStore.get(context))
        assertNull(PendingReferralStore.pendingCodeFlow.value)
    }

    @Test
    fun uninvitedUserGetsLatestCodeToShowAndKeepsItCached() {
        PendingReferralStore.save(context, "first1")
        PendingReferralStore.save(context, "second")

        assertEquals("SECOND", PendingReferralStore.getAfterInvitedCheck(context, false))
        assertEquals("SECOND", PendingReferralStore.get(context))
    }

    @Test
    fun failedInvitedCheckDoesNotShowAndKeepsCodeCachedForRetry() {
        PendingReferralStore.save(context, "first1")

        assertNull(PendingReferralStore.getAfterInvitedCheck(context, null))
        assertEquals("FIRST1", PendingReferralStore.get(context))
    }

    private class InMemoryPrefsContext : ContextWrapper(null) {
        private val prefsByName = mutableMapOf<String, SharedPreferences>()

        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            prefsByName.getOrPut(name) { InMemorySharedPreferences() }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(key: String, defValue: String?): String? =
            values[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String, defValue: Int): Int =
            values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long =
            values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float =
            values[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private var cleared = false
            private val updates = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                if (value == null) {
                    updates.remove(key)
                    removals.add(key)
                } else {
                    removals.remove(key)
                    updates[key] = value
                }
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (values == null) {
                    updates.remove(key)
                    removals.add(key)
                } else {
                    removals.remove(key)
                    updates[key] = values.toSet()
                }
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
                removals.remove(key)
                updates[key] = value
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
                removals.remove(key)
                updates[key] = value
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
                removals.remove(key)
                updates[key] = value
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
                removals.remove(key)
                updates[key] = value
            }

            override fun remove(key: String): SharedPreferences.Editor = apply {
                updates.remove(key)
                removals.add(key)
            }

            override fun clear(): SharedPreferences.Editor = apply {
                cleared = true
                updates.clear()
                removals.clear()
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (cleared) {
                    values.clear()
                }
                for (key in removals) {
                    values.remove(key)
                }
                values.putAll(updates)
            }
        }
    }
}
