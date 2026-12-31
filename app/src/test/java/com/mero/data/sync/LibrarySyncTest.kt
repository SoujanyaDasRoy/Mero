package com.mero.data.sync

import android.content.Context
import androidx.room.Room
import com.mero.data.LibraryRepository
import com.mero.data.SettingsStore
import com.mero.data.db.MeroDatabase
import com.mero.data.db.PlayEventEntity
import com.mero.domain.Song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** The share site's Mero ID routes, held in memory: newest blob per slot, numbered, sessions by token. */
private class FakeSite : MeroIdApi {
    class Acct(val proof: String) {
        val items = HashMap<String, Pair<Long, OutItem>>()
        var head = 0L
        var username: String? = null
        var wrapped: String? = null
        var auth: String? = null
    }

    val accounts = ArrayList<Acct>()
    val sessions = HashMap<String, Acct>() // token hash -> account
    var offline = false
    var dayLeft = Int.MAX_VALUE
    var writes = 0

    private fun acct(token: String) = sessions[SyncCrypto.tokenHash(token)] ?: throw LoggedOut()
    private fun guard() { if (offline) throw IOException("offline") }

    override suspend fun signUp(proof: String, sessionHash: String, name: String, existing: Boolean) = runCatching {
        guard()
        val a = accounts.firstOrNull { it.proof == proof } ?: if (existing) throw UnknownCode() else Acct(proof).also { accounts += it }
        sessions[sessionHash] = a
        a.username
    }

    override suspend fun login(username: String, auth: String, sessionHash: String, name: String) = runCatching {
        guard()
        val a = accounts.firstOrNull { it.username == username } ?: throw WrongPin(null)
        if (a.auth != auth) throw WrongPin(9)
        sessions[sessionHash] = a
        a.wrapped!!
    }

    override suspend fun setPin(proof: String, username: String, auth: String, wrapped: String) = runCatching {
        guard()
        val a = accounts.firstOrNull { it.proof == proof } ?: throw WrongPin(null)
        if (accounts.any { it !== a && it.username == username }) throw UsernameTaken()
        a.username = username; a.auth = auth; a.wrapped = wrapped
    }

    override suspend fun me(token: String) = runCatching {
        guard()
        val a = acct(token)
        Me(a.username, sessions.filterValues { it === a }.keys.mapIndexed { i, _ -> Session(i.toLong(), "device", 0, false) })
    }
    override suspend fun logOut(token: String, sessionId: Long) = runCatching { guard(); acct(token); Unit }
    override suspend fun logOutOthers(token: String) = runCatching { guard(); acct(token); Unit }

    override suspend fun delete(token: String) = runCatching {
        guard()
        val a = acct(token)
        accounts.remove(a)
        sessions.entries.removeAll { it.value === a }
        Unit
    }

    override suspend fun items(token: String, since: Long) = runCatching {
        guard()
        val a = acct(token)
        ItemPage(a.head, a.items.values.filter { it.first > since }.sortedBy { it.first }.take(1000).map { RemoteItem(it.first, it.second.blob) })
    }

    override suspend fun put(token: String, items: List<OutItem>) = runCatching {
        guard()
        val a = acct(token)
        if (items.size > dayLeft) throw Quota(0)
        dayLeft -= items.size
        for (i in items) {
            if (a.items[i.slot]?.second?.op == i.op) continue
            a.items[i.slot] = ++a.head to i
            writes++
        }
        a.head
    }

    override suspend fun loginRequest(token: String, code: String) = runCatching { "PC" to "pub" }
    override suspend fun approve(token: String, code: String, sealed: String) = runCatching { Unit }
}

private class PlainBox : SecretBox {
    override fun seal(plain: String) = plain
    override fun open(sealed: String) = sealed
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LibrarySyncTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val site = FakeSite()

    private inner class Phone(name: String) {
        val db = Room.inMemoryDatabaseBuilder(context, MeroDatabase::class.java).allowMainThreadQueries().build()
        val library = LibraryRepository(db.dao())
        val settings = SettingsStore(context, "settings-$name")
        val store = MeroIdStore(context, PlainBox(), "meroid-$name")
        val state = LibraryState(context, db.dao(), settings) { store.deviceId }
        val sync = LibrarySync(db.dao(), site, state, store)
        val id = MeroId(site, store, db.dao(), sync) { name }
        suspend fun likes() = db.dao().likedNow().map { it.id }.sorted()
        suspend fun playlistIds(pl: String) = library.playlistSongs(pl).first().map { it.id }
    }

    private val phones = ArrayList<Phone>()
    private fun phone(name: String) = Phone(name).also { phones += it }

    @After fun tearDown() = phones.forEach { it.db.close() }

    private fun song(id: String) = Song(id = id, title = "Title $id", artist = "Artist", album = "Album", durationSec = 100, thumbnailUrl = null)

    @Test fun `turning on makes the Mero ID and copies the library in`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x"), song("y")))
        a.library.toggleLiked(song("x"))
        val pl = a.library.createPlaylist("Road trip")
        a.library.addToPlaylist(pl, song("y"))

        a.id.ensureAndSync().getOrThrow()

        assertEquals(MeroIdStore.State.ON, a.store.state)
        assertNotNull(a.store.account())
        assertEquals(1, site.accounts.size)
        assertTrue(site.accounts[0].items.size >= 3) // a like, the playlist and its song
    }

    @Test fun `the live connection hears of another Mero ID and of none`() = runBlocking {
        val a = phone("a")
        assertNull(a.store.token.value)
        a.id.turnOn().getOrThrow()
        val first = a.store.token.value
        assertEquals(a.store.account()!!.token, first)

        val b = phone("b")
        b.id.turnOn().getOrThrow()
        a.id.logInWithRecoveryCode(b.store.account()!!.recoveryCode).getOrThrow()
        assertEquals(a.store.account()!!.token, a.store.token.value)
        assertTrue(a.store.token.value != first)

        a.id.turnOff().getOrThrow()
        assertNull(a.store.token.value)
    }

    @Test fun `at start a phone with no Mero ID makes none and waits to be asked`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.library.toggleLiked(song("x"))

        a.id.resume().getOrThrow()

        assertEquals(MeroIdStore.State.NEVER, a.store.state)
        assertNull(a.store.account())
        assertEquals(0, site.accounts.size)
    }

    @Test fun `at start a phone that has a Mero ID syncs`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x"), song("y")))
        a.id.turnOn().getOrThrow() // the person said yes to the offer
        val before = site.writes
        a.library.toggleLiked(song("y"))

        a.id.resume().getOrThrow()

        assertTrue("the like was sent", site.writes > before)
        assertEquals(MeroIdStore.State.ON, a.store.state)
    }

    @Test fun `the offer comes at first, then not for a week after Not now, and never once there is a Mero ID`() {
        val a = phone("a")
        val day = 24 * 60 * 60 * 1000L
        assertTrue(a.store.offerDue(1_000 * day))
        a.store.offeredAt = 1_000 * day // Not now
        assertFalse(a.store.offerDue(1_003 * day))
        assertTrue(a.store.offerDue(1_008 * day))
        a.store.state = MeroIdStore.State.OFF // turned off on purpose: not asked again
        assertFalse(a.store.offerDue(2_000 * day))
    }

    @Test fun `a second phone logging in gets the whole library and uploads nothing twice`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x"), song("y")))
        a.library.toggleLiked(song("x"))
        val pl = a.library.createPlaylist("Road trip")
        a.library.addToPlaylist(pl, song("y"))
        a.library.addToPlaylist(pl, song("x"))
        a.id.ensureAndSync().getOrThrow()
        val code = a.id.recoveryCode()!!

        val b = phone("b")
        b.id.logInWithRecoveryCode(code).getOrThrow()

        assertEquals(listOf("x"), b.likes())
        assertEquals(listOf("y", "x"), b.playlistIds(pl))
        assertEquals("Road trip", b.db.dao().playlistNow(pl)!!.name)
        val writes = site.writes
        b.sync.sync().getOrThrow()
        assertEquals("nothing is sent twice", writes, site.writes)
    }

    @Test fun `a like, an unlike and a playlist edit travel both ways`() = runBlocking {
        val a = phone("a"); val b = phone("b")
        a.library.saveSongs(listOf(song("x"), song("y")))
        a.id.ensureAndSync().getOrThrow()
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()

        a.library.toggleLiked(song("x"))
        a.sync.sync().getOrThrow()
        b.sync.sync().getOrThrow()
        assertEquals(listOf("x"), b.likes())

        b.library.toggleLiked(song("x")) // unlike on b
        b.sync.sync().getOrThrow()
        a.sync.sync().getOrThrow()
        assertEquals(emptyList<String>(), a.likes())

        val pl = b.library.createPlaylist("New")
        b.library.addToPlaylist(pl, song("y"))
        b.sync.sync().getOrThrow(); a.sync.sync().getOrThrow()
        assertEquals(listOf("y"), a.playlistIds(pl))
        b.library.removeFromPlaylist(pl, "y")
        b.sync.sync().getOrThrow(); a.sync.sync().getOrThrow()
        assertEquals(emptyList<String>(), a.playlistIds(pl))
        b.library.deletePlaylist(pl)
        b.sync.sync().getOrThrow(); a.sync.sync().getOrThrow()
        assertNull(a.db.dao().playlistNow(pl))
    }

    @Test fun `an edit made on this phone since the last sync beats the other phone's`() = runBlocking {
        val a = phone("a"); val b = phone("b")
        a.library.saveSongs(listOf(song("x")))
        val pl = a.library.createPlaylist("Old name")
        a.id.ensureAndSync().getOrThrow()
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()

        a.library.renamePlaylist(pl, "From A")
        a.sync.sync().getOrThrow()
        b.library.renamePlaylist(pl, "From B") // b hasn't synced since
        b.sync.sync().getOrThrow()
        a.sync.sync().getOrThrow()

        assertEquals("From B", b.db.dao().playlistNow(pl)!!.name)
        assertEquals("From B", a.db.dao().playlistNow(pl)!!.name)
    }

    @Test fun `plays from another phone arrive, and the phone's own are not copied back`() = runBlocking {
        val a = phone("a"); val b = phone("b")
        a.library.saveSongs(listOf(song("x")))
        val now = System.currentTimeMillis()
        a.db.dao().insertPlayEvent(PlayEventEntity(trackId = "x", artistKey = "artist", startedAtMs = now, listenedMs = 90_000, durationMs = 100_000, origin = "USER_CHOSE", restarted = false, finalized = true))
        a.id.ensureAndSync().getOrThrow()
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()

        val onB = b.db.dao().lastPlayEvents(10)
        assertEquals(1, onB.size)
        assertEquals(a.store.deviceId, onB[0].device)
        a.sync.sync().getOrThrow(); b.sync.sync().getOrThrow()
        assertEquals(1, a.db.dao().lastPlayEvents(10).size)
        assertEquals(1, b.db.dao().lastPlayEvents(10).size)
        assertEquals("b's own snapshot has no plays of a's", 0, b.state.snapshot().count { it.kind == "plays" })
    }

    @Test fun `not interested travels to the other phone`() = runBlocking {
        val a = phone("a")
        a.id.ensureAndSync().getOrThrow()
        val b = phone("b")
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()
        com.mero.data.Nopes.mark(a.settings, "dQw4w9WgXcQ", "rick astley", 1_000L)
        a.sync.sync().getOrThrow()
        b.sync.sync().getOrThrow()
        assertEquals(mapOf("dQw4w9WgXcQ" to (1_000L to "rick astley")), com.mero.data.Nopes.all(b.settings))
    }

    @Test fun `not now travels with its end, and taking it back does too`() = runBlocking {
        val a = phone("a")
        a.id.ensureAndSync().getOrThrow()
        val b = phone("b")
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()
        val until = System.currentTimeMillis() + 30 * 86_400_000L
        com.mero.data.NotNow.set(a.settings, "dQw4w9WgXcQ", until)
        com.mero.data.NotNow.set(a.settings, "expired1234", 1_000L)
        a.sync.sync().getOrThrow(); b.sync.sync().getOrThrow()
        assertEquals(mapOf("dQw4w9WgXcQ" to until), com.mero.data.NotNow.all(b.settings))
        com.mero.data.NotNow.set(b.settings, "dQw4w9WgXcQ", 0)
        b.sync.sync().getOrThrow(); a.sync.sync().getOrThrow()
        assertEquals(emptyMap<String, Long>(), com.mero.data.NotNow.all(a.settings))
    }

    @Test fun `preferences of the account win when a phone joins`() = runBlocking {
        val a = phone("a"); val b = phone("b")
        a.settings.putString(SettingsStore.ACCENT, "peach")
        a.id.ensureAndSync().getOrThrow()
        b.settings.putString(SettingsStore.ACCENT, "violet")
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()
        assertEquals("peach", b.settings.string(SettingsStore.ACCENT, ""))
    }

    @Test fun `offline changes are sent when the phone is back online`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.id.ensureAndSync().getOrThrow()
        a.library.toggleLiked(song("x"))
        site.offline = true
        assertTrue(a.sync.sync().isFailure)
        assertEquals("Not synced yet", a.store.lastError)
        site.offline = false
        a.sync.sync().getOrThrow()
        assertNull(a.store.lastError)
    }

    @Test fun `a lost reply doesn't make the same change twice`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.library.toggleLiked(song("x"))
        a.id.ensureAndSync().getOrThrow()
        val writes = site.writes
        // The site had the batch but the phone never heard: its baseline is lost, the change goes again.
        a.db.dao().clearSyncState()
        a.sync.sync().getOrThrow()
        assertEquals(writes, site.writes)
    }

    @Test fun `the daily allowance running out stops quietly and carries on later`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs((1..5).map { song("s$it") })
        (1..5).forEach { a.library.toggleLiked(song("s$it")) }
        site.dayLeft = 0
        a.id.ensure().getOrThrow()
        val first = a.sync.sync()
        assertTrue(first.exceptionOrNull() is Quota)
        assertEquals("Copying continues tomorrow", a.store.lastError)
        site.dayLeft = Int.MAX_VALUE
        a.sync.sync().getOrThrow()
        assertEquals(5, site.accounts[0].items.size)
    }

    @Test fun `logged out elsewhere stops syncing and keeps the library`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.library.toggleLiked(song("x"))
        a.id.ensureAndSync().getOrThrow()
        site.sessions.clear()
        assertTrue(a.sync.sync().exceptionOrNull() is LoggedOut)
        assertEquals(MeroIdStore.State.OFF, a.store.state)
        assertNull(a.store.account())
        assertEquals(listOf("x"), a.likes())
    }

    @Test fun `turning sync off deletes the synced copy and nothing on the phone`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.library.toggleLiked(song("x"))
        a.id.ensureAndSync().getOrThrow()
        a.id.turnOff().getOrThrow()
        assertTrue(site.accounts.isEmpty())
        assertEquals(MeroIdStore.State.OFF, a.store.state)
        assertEquals(listOf("x"), a.likes())
        a.id.ensure().getOrThrow()
        assertTrue("still off after a restart", site.accounts.isEmpty())
    }

    @Test fun `choosing a username and PIN lets another phone log in with them`() = runBlocking {
        val a = phone("a"); val b = phone("b")
        a.library.saveSongs(listOf(song("x")))
        a.library.toggleLiked(song("x"))
        a.id.ensureAndSync().getOrThrow()
        a.id.setCredentials("Sou.Jan", "123456").getOrThrow()
        b.id.logIn("sou.jan", "123456").getOrThrow()
        assertEquals(listOf("x"), b.likes())
        assertTrue(b.id.logIn("sou.jan", "000000").isFailure)
    }

    @Test fun `a phone that already made its own Mero ID joins another and its own is deleted`() = runBlocking {
        val a = phone("a"); val b = phone("b")
        a.library.saveSongs(listOf(song("x"), song("z")))
        a.library.toggleLiked(song("x"))
        a.id.ensureAndSync().getOrThrow()
        b.library.saveSongs(listOf(song("z")))
        b.library.toggleLiked(song("z"))
        b.id.ensureAndSync().getOrThrow()
        assertEquals(2, site.accounts.size)

        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow()

        assertEquals(1, site.accounts.size)
        assertEquals(listOf("x", "z"), b.likes())
        a.sync.sync().getOrThrow()
        assertEquals(listOf("x", "z"), a.likes())
    }

    @Test fun `a mistyped recovery code makes no account and leaves this phone's Mero ID alone`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.id.ensureAndSync().getOrThrow()
        val accounts = site.accounts.size

        val r = a.id.logInWithRecoveryCode(SyncCrypto.newRecoveryCode())

        assertTrue(r.exceptionOrNull() is UnknownCode)
        assertEquals(accounts, site.accounts.size)
        assertEquals(MeroIdStore.State.ON, a.store.state)
        assertNotNull(a.store.account())
    }

    @Test fun `moving to another Mero ID keeps the old one while another device is in it`() = runBlocking {
        val a = phone("a"); val b = phone("b"); val other = phone("other")
        a.id.ensureAndSync().getOrThrow()
        b.id.logInWithRecoveryCode(a.id.recoveryCode()!!).getOrThrow() // b shares a's Mero ID
        other.id.ensureAndSync().getOrThrow()

        a.id.logInWithRecoveryCode(other.id.recoveryCode()!!).getOrThrow()

        assertEquals("b still has its Mero ID", 2, site.accounts.size)
        b.sync.sync().getOrThrow()
        assertEquals(MeroIdStore.State.ON, b.store.state)
    }

    @Test fun `a phone alone in its Mero ID deletes it when it moves to another`() = runBlocking {
        val a = phone("a"); val other = phone("other")
        a.id.ensureAndSync().getOrThrow()
        other.id.ensureAndSync().getOrThrow()

        a.id.logInWithRecoveryCode(other.id.recoveryCode()!!).getOrThrow()

        assertEquals(1, site.accounts.size)
    }

    @Test fun `a restored phone whose Mero ID secrets can't be opened starts a new one`() = runBlocking {
        val a = phone("a")
        a.library.saveSongs(listOf(song("x")))
        a.library.toggleLiked(song("x"))
        a.store.state = MeroIdStore.State.ON // as if restored: marked on, but no account it can read

        a.id.ensureAndSync().getOrThrow()

        assertNotNull(a.store.account())
        assertEquals(listOf("x"), a.likes())
        assertEquals(1, site.accounts.size)
    }
}
