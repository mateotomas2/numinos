package io.github.mateotomas2.numinos.launcher

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException

/** Runs a model over texts. */
interface Thinker {
    /** The first time it also leaves the files of [folder] ready. */
    @Throws(IOException::class)
    suspend fun placeOf(model: SearchModel, folder: File, text: String): FloatArray

    /** Frees the memory until the next time. */
    fun rest()
}

/** The model lives here, in a process of its own, so that the home screen survives if it takes too much memory. */
class ThinkerService : Service() {
    private var loaded: Pair<SearchModel, SearchModel.Loaded>? = null

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != ASK || reply == null) return super.onTransact(code, data, reply, flags)
            val answer = runCatching { placeOf(SearchModel.valueOf(data.readString()!!), File(data.readString()!!), data.readString()!!) }
            reply.writeFloatArray(answer.getOrNull())
            return true
        }
    }

    @Synchronized
    private fun placeOf(model: SearchModel, folder: File, text: String): FloatArray {
        loaded?.takeIf { it.first == model }?.let { return it.second.placeOf(text) }
        close()
        model.prepare(folder)
        return model.load(folder).also { loaded = model to it }.placeOf(text)
    }

    @Synchronized
    private fun close() {
        loaded?.second?.close()
        loaded = null
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        close()
    }

    companion object {
        const val ASK = IBinder.FIRST_CALL_TRANSACTION
    }
}

/** Asks the [ThinkerService]. */
class RemoteThinker(private val context: Context) : Thinker {
    private val lock = Mutex()
    private var service: CompletableDeferred<IBinder>? = null
    private var connection: ServiceConnection? = null

    override suspend fun placeOf(model: SearchModel, folder: File, text: String): FloatArray = lock.withLock {
        val binder = withContext(Dispatchers.Main) { connect() }
        try {
            withContext(Dispatchers.IO) { ask(binder, model, folder, text) }
        } catch (gone: RemoteException) {
            rest() // Android took its process away. The next time it starts again.
            throw IOException(gone)
        }
    }

    private suspend fun connect(): IBinder {
        service?.let { known -> if (known.isCompleted && known.await().isBinderAlive) return known.await() }
        rest()
        val next = CompletableDeferred<IBinder>()
        val link = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                next.complete(binder)
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit // The next call finds out.
        }
        service = next
        connection = link
        if (!context.bindService(Intent(context, ThinkerService::class.java), link, Context.BIND_AUTO_CREATE)) {
            rest()
            throw IOException("The service is not there")
        }
        return try {
            withTimeout(20_000) { next.await() }
        } catch (slow: kotlinx.coroutines.TimeoutCancellationException) {
            rest()
            throw IOException(slow)
        }
    }

    private fun ask(binder: IBinder, model: SearchModel, folder: File, text: String): FloatArray {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeString(model.name)
            data.writeString(folder.path)
            data.writeString(text)
            binder.transact(ThinkerService.ASK, data, reply, 0)
            return reply.createFloatArray() ?: throw IOException("The model failed")
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    override fun rest() {
        connection?.let(context::unbindService)
        connection = null
        service = null
    }
}
