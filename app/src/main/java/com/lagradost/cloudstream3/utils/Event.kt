package com.lagradost.cloudstream3.utils

/**
 * (v0.2.6) Verbatim from upstream (CloudStream app module). Restored
 * because plugins reference it (StremioX / StreamPlay / Ultima reach
 * MainActivity.Companion events of this type in their load closure);
 * without it those plugins fail verification with load_class_missing.
 * No Android or CloudStream-UI dependency.
 */
class Event<T> {
    private val observers = mutableSetOf<(T) -> Unit>()

    val size: Int get() = observers.size

    operator fun plusAssign(observer: (T) -> Unit) {
        synchronized(observers) {
            observers.add(observer)
        }
    }

    operator fun minusAssign(observer: (T) -> Unit) {
        synchronized(observers) {
            observers.remove(observer)
        }
    }

    operator fun invoke(value: T) {
        // (v2.6.2 StreamPlay) Observer-isolated snapshot invoke:
        // the old shape called every observer under the lock, so
        // one plugin observer throwing (or subscribing /
        // unsubscribing inside its callback) broke every later
        // observer and could deadlock against a concurrent
        // plusAssign. Snapshot first, then call each observer in
        // its own guard — a broken plugin callback must never
        // break the host or the other plugins.
        val snapshot = synchronized(observers) { observers.toList() }
        for (observer in snapshot) {
            try {
                observer(value)
            } catch (e: Throwable) {
                // (v2.11.2 F16) Error isolation too: a plugin
                // observer throwing NoClassDefFoundError /
                // AbstractMethodError must not skip later
                // observers or break the host.
                android.util.Log.e("Event", "observer threw: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}

class EmptyEvent {
    private val observers = mutableSetOf<Runnable>()

    val size: Int get() = observers.size

    operator fun plusAssign(observer: Runnable) {
        synchronized(observers) {
            observers.add(observer)
        }
    }

    operator fun minusAssign(observer: Runnable) {
        synchronized(observers) {
            observers.remove(observer)
        }
    }

    operator fun invoke() {
        // (v2.6.2) Same observer isolation as Event above.
        val snapshot = synchronized(observers) { observers.toList() }
        for (observer in snapshot) {
            try {
                observer.run()
            } catch (e: Throwable) {
                // (v2.11.2 F16) Error isolation too: a plugin
                // observer throwing NoClassDefFoundError /
                // AbstractMethodError must not skip later
                // observers or break the host.
                android.util.Log.e("Event", "observer threw: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
