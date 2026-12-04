package com.saif.hisab

/**
 * Runtime state for the PIN app lock (the PIN itself and its enabled flag
 * live in [Session]; this object only tracks the current process).
 *
 * A fresh process starts locked ([unlocked] = false). After a successful
 * PIN entry the process is unlocked until it has spent more than
 * [RELOCK_AFTER_MS] fully in the background; HisabApp's lifecycle callbacks
 * maintain [backgroundedAt] and re-lock on return.
 */
object AppLock {

    /** How long the app may stay in the background before the PIN is due again. */
    const val RELOCK_AFTER_MS = 5 * 60 * 1000L

    @Volatile
    var unlocked: Boolean = false

    /** Wall-clock time the app last went fully to the background (0 = foreground / never). */
    @Volatile
    var backgroundedAt: Long = 0L

    /** True while the lock screen is already being launched/shown (no double launches). */
    @Volatile
    var lockLaunchInFlight: Boolean = false

    /** The lock applies only when a PIN exists and the feature is switched on. */
    fun isArmed(): Boolean = Session.hasPin() && Session.pinEnabled()

    /** True when the PIN must be entered before the app may be used. */
    fun isLocked(): Boolean = isArmed() && !unlocked

    fun onUnlocked() {
        unlocked = true
        lockLaunchInFlight = false
    }

    fun onLocked() {
        unlocked = false
    }
}
