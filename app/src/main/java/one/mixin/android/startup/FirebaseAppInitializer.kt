package one.mixin.android.startup

import android.content.Context
import android.util.Log
import androidx.startup.Initializer
import com.google.firebase.FirebaseApp

class FirebaseAppInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            runCatching {
                FirebaseApp.initializeApp(context)
            }.onFailure {
                Log.e("FirebaseAppInitializer", "Failed to initialize FirebaseApp", it)
            }
        }
    }

    override fun dependencies() = emptyList<Class<out Initializer<*>>>()
}
