package one.mixin.android.ui.search

import kotlin.test.Test
import kotlin.test.assertEquals
import one.mixin.android.vo.MaoUser
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SearchFragmentTest {
    @Test
    fun searchDebounceIsHalfSecond() {
        assertEquals(500L, SearchFragment.SEARCH_DEBOUNCE)
    }

    @Test
    fun searchAdapterClearRemovesUrlMaoUserAndTip() {
        val adapter = SearchAdapter()
        adapter.query = "https://mixin.one"
        adapter.setUrlData("https://mixin.one")
        adapter.setMaoUser(
            MaoUser(
                maoName = "test.mao",
                userId = "user-1",
                identityNumber = "7000100001",
                fullName = "Test",
                avatarUrl = null,
                isVerified = false,
            ),
        )
        assertEquals(2, adapter.itemCount)

        adapter.query = ""
        adapter.clear()

        assertEquals(0, adapter.itemCount)
    }
}
