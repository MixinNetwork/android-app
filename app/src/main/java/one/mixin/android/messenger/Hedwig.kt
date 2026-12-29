package one.mixin.android.messenger

interface Hedwig {
    // Start a loop task
    fun takeOff()

    // Stop a loop task
    fun land()

    fun onFloodMessagesInserted(count: Int = 1)
}
