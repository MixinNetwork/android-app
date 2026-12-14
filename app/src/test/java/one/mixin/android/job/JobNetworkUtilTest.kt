@file:Suppress("DEPRECATION")

package one.mixin.android.job

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.net.NetworkRequest
import androidx.test.core.app.ApplicationProvider
import com.birbit.android.jobqueue.network.NetworkUtil
import one.mixin.android.vo.LinkState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetworkInfo
import timber.log.Timber

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, shadows = [JobNetworkUtilTest.RejectingConnectivityManager::class])
class JobNetworkUtilTest {
    @Test
    fun quotaExhaustionKeepsNetworkStatusAndLinkNotifications() {
        val failure =
            Class.forName("android.net.ConnectivityManager\$TooManyRequestsException")
                .asSubclass(RuntimeException::class.java).getDeclaredConstructor().newInstance()
        assertFallback(failure, "Failed to register network callback: too many requests")
    }

    @Test
    fun securityExceptionKeepsNetworkStatusAndLinkNotifications() {
        assertFallback(SecurityException(), "Failed to register network callback")
    }

    private fun assertFallback(failure: RuntimeException, expectedLog: String) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = Shadow.extract<RejectingConnectivityManager>(context.getSystemService(ConnectivityManager::class.java))
        manager.failure = failure
        manager.setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED),
        )
        val logs = mutableListOf<String>()
        val tree =
            object : Timber.Tree() {
                override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                    if (t === failure) logs += message.lineSequence().first()
                }
            }
        Timber.plant(tree)
        try {
            val linkState = LinkState()
            val util = JobNetworkUtil(context, linkState)
            assertEquals(NetworkUtil.UNMETERED, util.getNetworkStatus(context))
            val updates = mutableListOf<Int>()
            util.setListener { updates += it }
            linkState.state = LinkState.ONLINE
            linkState.state = LinkState.OFFLINE
            assertEquals(listOf(NetworkUtil.WEB_SOCKET, NetworkUtil.UNMETERED), updates)
            assertEquals(1, manager.attempts)
            assertEquals(listOf(expectedLog), logs)
        } finally {
            Timber.uproot(tree)
        }
    }

    @Implements(ConnectivityManager::class)
    class RejectingConnectivityManager : ShadowConnectivityManager() {
        lateinit var failure: RuntimeException
        var attempts = 0

        @Implementation
        override fun registerNetworkCallback(request: NetworkRequest, callback: ConnectivityManager.NetworkCallback) {
            attempts++
            throw failure
        }
    }
}
