package com.mero.data.sync

import com.mero.data.db.MeroDao
import com.mero.data.db.SyncStateEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Most items per request, and a body size kept under the site's 1 MB limit with room to spare. */
const val MAX_PUSH_ITEMS = 1000
const val MAX_PUSH_CHARS = 900_000

/**
 * Keeps the library in step with the Mero ID's encrypted copy on the share site.
 *
 * No per-edit bookkeeping: each sync reads the library as it is ([LibraryState.snapshot]) and compares it
 * with what the site holds for each slot ([SyncStateEntity], the baseline). So nothing can be missed,
 * whichever screen or backup changed the library.
 *
 * 1. Pull everything after the last seq. A remote item is written into the library unless this device has
 *    changed the same thing since the last sync (then this device's edit is newer and is sent next).
 * 2. Push every item whose content differs from the baseline; a thing gone from the library goes as a
 *    tombstone. The baseline moves only after the site has accepted a batch, so a failure resends.
 */
class LibrarySync(
    private val dao: MeroDao,
    private val api: MeroIdApi,
    private val state: LibraryState,
    private val store: MeroIdStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    suspend fun sync(): Result<Unit> = mutex.withLock {
        val account = store.account() ?: return Result.success(Unit)
        val result = runCatching { run(account) }
        result.exceptionOrNull().let { e ->
            store.lastError = when (e) {
                null -> null
                is Quota -> "Copying continues tomorrow"
                is LoggedOut -> "This device was logged out"
                else -> "Not synced yet"
            }
        }
        if (result.isSuccess) store.lastSynced = now()
        if (result.exceptionOrNull() is LoggedOut) {
            // Logged out from another device or the Mero ID was deleted: stop, keep the library as it is.
            store.forget()
            store.state = MeroIdStore.State.OFF
            dao.clearSyncState()
        }
        result
    }

    private suspend fun run(account: Account) {
        val keys = SyncCrypto.keys(account.recoveryCode)
        val base = dao.syncState().associateBy { it.slot }.toMutableMap()
        val changed = HashMap<String, SyncStateEntity>() // only these are written back: the baseline can be thousands of rows
        fun setBase(e: SyncStateEntity) {
            base[e.slot] = e
            changed[e.slot] = e
        }
        fun slotOf(i: SyncItem) = keys.slot(i.kind, i.key)

        // 1. pull
        val before = state.snapshot(now()).associateBy(::slotOf)
        val applied = HashMap<String, SyncItem>()
        var since = store.since
        while (true) {
            val page = api.items(account.token, since).getOrThrow()
            for (r in page.items) {
                val item = keys.openOrNull(r.blob)?.let(SyncItem::parse) ?: continue
                val slot = slotOf(item)
                if (!state.isOwn(item)) {
                    state.apply(item) // another device's plays: only that device writes them
                    continue
                }
                val local = before[slot]?.hash
                val known = base[slot]?.hash
                val untouched = local == known || (item.kind == "pref" && known == null)
                if (local == item.hash) {
                    setBase(SyncStateEntity(slot, item.kind, item.key, item.hash))
                } else if (untouched) {
                    state.apply(item)
                    applied[slot] = item
                }
            }
            since = page.items.lastOrNull()?.seq ?: since
            if (page.items.isEmpty() || since >= page.head) break
        }

        // What the library looks like now, after the remote changes. The baseline for an applied slot is the
        // library's own reading of it, so a value stored slightly differently here (a re-encoded cover) is not
        // sent back as if it were an edit.
        val after = state.snapshot(now()).associateBy(::slotOf)
        applied.forEach { (slot, item) ->
            setBase(SyncStateEntity(slot, item.kind, item.key, after[slot]?.hash ?: tombstone(item.kind, item.key)))
        }
        dao.putSyncState(changed.values.toList())
        store.since = since

        // 2. push
        val out = buildList {
            after.forEach { (slot, item) -> if (base[slot]?.hash != item.hash) add(slot to item) }
            base.values.forEach { b ->
                if (b.slot !in after && b.hash != tombstone(b.kind, b.key)) add(b.slot to SyncItem(b.kind, b.key, null))
            }
        }
        var batch = ArrayList<Pair<String, SyncItem>>()
        var blobs = ArrayList<OutItem>()
        var chars = 0
        suspend fun flush() {
            if (blobs.isEmpty()) return
            api.put(account.token, blobs).getOrThrow()
            dao.putSyncState(batch.map { (slot, item) -> SyncStateEntity(slot, item.kind, item.key, item.hash) })
            batch = ArrayList(); blobs = ArrayList(); chars = 0
        }
        for ((slot, item) in out) {
            val blob = keys.seal(item.json(now()))
            if (blobs.size == MAX_PUSH_ITEMS || chars + blob.length > MAX_PUSH_CHARS) flush()
            batch += slot to item
            // The same content always gets the same op, so a batch resent after a lost reply changes nothing.
            blobs += OutItem(slot, item.hash.take(32), blob)
            chars += blob.length + 64
        }
        flush()
    }

    private fun tombstone(kind: String, key: String) = SyncItem.hashOf(kind, key, null)
}
