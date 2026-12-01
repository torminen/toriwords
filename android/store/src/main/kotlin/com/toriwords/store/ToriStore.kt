package com.toriwords.store

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Owner of `user.sqlite`. All writes go through [write], which stamps clocks, fills the outbox and runs the post-write
 * maintenance (canonical IDs, duplicate merge, Card creation, replay) in the same transaction. Every public method is one
 * transaction.
 */
class ToriStore private constructor(val database: ToriDatabase, private val clock: () -> Long) {

    /** Called after a committed local write that queued outbox rows (not for applied cloud pages). */
    @Volatile var onLocalChange: (() -> Unit)? = null

    /** Unix ms from the injected clock. */
    internal val now: Long get() = clock()

    private val _version = MutableStateFlow(0L)

    /** Bumped after every committed [write] (local edits and applied cloud pages): UI re-reads on change. */
    val version: StateFlow<Long> = _version.asStateFlow()

    /** One write transaction with clock stamping and post-write maintenance. */
    internal suspend fun <T> write(body: suspend (Tx) -> T): T {
        var notify = false
        val result = database.useWriterConnection { t ->
            t.immediateTransaction {
                val tx = Tx.begin(Sql(this), clock())
                val result = body(tx)
                tx.finish()
                notify = tx.outboxed && !tx.pulled
                result
            }
        }
        _version.update { it + 1 }
        if (notify) onLocalChange?.invoke()
        return result
    }

    /** A write transaction without clocks or maintenance (sync bookkeeping). */
    internal suspend fun <T> writeRaw(body: suspend (Sql) -> T): T = database.useWriterConnection { t -> t.immediateTransaction { body(Sql(this)) } }

    /** Read-only access for queries, one consistent snapshot. */
    suspend fun <T> read(body: suspend (StoreReader) -> T): T = database.useReaderConnection { t -> t.deferredTransaction { body(StoreReader(Sql(this))) } }

    fun close() = database.close()

    companion object {
        val NEW_WORDS_PER_DAY_RANGE = 0..50

        /** `now` returns Unix ms; injectable for tests. */
        fun open(context: Context, name: String = "user.sqlite", now: () -> Long = System::currentTimeMillis): ToriStore = ToriStore(configure(Room.databaseBuilder<ToriDatabase>(context, name)), now)

        fun inMemory(context: Context, now: () -> Long = System::currentTimeMillis): ToriStore = ToriStore(configure(Room.inMemoryDatabaseBuilder<ToriDatabase>(context)), now)

        private fun configure(b: RoomDatabase.Builder<ToriDatabase>): ToriDatabase = b
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(ToriDatabase.Create)
            .build()
    }
}

/** Read-only query surface (queries live in extensions). `sql` is for diagnostics and tests. */
class StoreReader internal constructor(val sql: Sql)
