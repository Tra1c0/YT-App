package com.github.libretube.repo

import com.github.libretube.db.obj.SubscriptionGroup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtGroupEditTest {
    /** As the database on the phone: the name is the id, and creating replaces what has that name. */
    private class Phone(vararg start: SubscriptionGroup) : YtGroupEdit.Groups {
        val stored = LinkedHashMap<String, SubscriptionGroup>().apply { start.forEach { put(it.name, it) } }

        override suspend fun all() = stored.values.sortedBy { it.index }.map { it.copy(id = it.name) }
        override suspend fun create(name: String): String {
            stored[name] = SubscriptionGroup(name)
            return name
        }
        override suspend fun rename(id: String, name: String) {
            stored[name] = stored.remove(id)!!.copy(name = name)
        }
        override suspend fun add(id: String, channelId: String) = change(id) { it + channelId }
        override suspend fun remove(id: String, channelId: String) = change(id) { it - channelId }
        override suspend fun order(ids: List<String>) = ids.forEachIndexed { i, id ->
            stored[id]?.let { stored[id] = it.copy(index = i) }
        }
        private fun change(id: String, edit: (List<String>) -> List<String>) {
            stored[id] = stored[id]!!.let { it.copy(channels = edit(it.channels)) }
        }
        fun channels(name: String) = stored[name]?.channels?.sorted()
        fun names() = stored.values.sortedBy { it.index }.map { it.name }
    }

    /** As a sync server: ids of its own, which a new name does not change. */
    private class Server(vararg start: SubscriptionGroup) : YtGroupEdit.Groups {
        val stored = start.associateBy { it.id }.toMutableMap()
        override suspend fun all() = stored.values.toList()
        override suspend fun create(name: String) = "id-$name".also { stored[it] = SubscriptionGroup(name, emptyList(), 0, it) }
        override suspend fun rename(id: String, name: String) { stored[id] = stored[id]!!.copy(name = name) }
        override suspend fun add(id: String, channelId: String) { stored[id] = stored[id]!!.let { it.copy(channels = it.channels + channelId) } }
        override suspend fun remove(id: String, channelId: String) { stored[id] = stored[id]!!.let { it.copy(channels = it.channels - channelId) } }
        override suspend fun order(ids: List<String>) = Unit
    }

    private val news = SubscriptionGroup("News", listOf("a", "b"), 0, "News")
    private val music = SubscriptionGroup("Music", listOf("m"), 1, "Music")

    @Test
    fun addingAChannelKeepsTheOthers() = runBlocking {
        val phone = Phone(news, music)
        YtGroupEdit(phone).save(news, "News", listOf("a", "b", "c"), listOf(news, music))
        assertEquals(listOf("a", "b", "c"), phone.channels("News"))
        assertEquals(listOf("m"), phone.channels("Music"))
    }

    @Test
    fun takingAChannelOutKeepsTheOthers() = runBlocking {
        val phone = Phone(news, music)
        YtGroupEdit(phone).save(news, "News", listOf("b"), listOf(news, music))
        assertEquals(listOf("b"), phone.channels("News"))
    }

    @Test
    fun aNewNameLeavesNoOldGroupBehind() = runBlocking {
        val phone = Phone(news, music)
        YtGroupEdit(phone).save(news, "World", listOf("a", "c"), listOf(news, music))
        assertEquals(listOf("World", "Music"), phone.names())
        assertEquals(listOf("a", "c"), phone.channels("World"))
    }

    @Test
    fun aNewGroupIsMadeWithItsChannels() = runBlocking {
        val phone = Phone(news)
        val shown = YtGroupEdit(phone).save(SubscriptionGroup(""), "Sport", listOf("s", "t"), listOf(news))
        assertEquals(listOf("s", "t"), phone.channels("Sport"))
        assertEquals(listOf("News", "Sport"), shown.map { it.name })
        assertEquals("the order on screen is the one stored", listOf("News", "Sport"), phone.names())
    }

    @Test
    fun channelsLostEarlierComeBackWithTheNextSave() = runBlocking {
        // the screen still shows both, the store lost "a"
        val phone = Phone(news.copy(channels = listOf("b")), music)
        YtGroupEdit(phone).save(news, "News", listOf("a", "b", "c"), listOf(news, music))
        assertEquals(listOf("a", "b", "c"), phone.channels("News"))
    }

    @Test
    fun anEditedGroupStaysInItsPlace() = runBlocking {
        val shown = YtGroupEdit(Phone(news, music)).save(news, "World", listOf("a"), listOf(news, music))
        assertEquals(listOf("World", "Music"), shown.map { it.name })
        assertEquals("World", shown[0].id)
        assertEquals(listOf("a"), shown[0].channels)
    }

    @Test
    fun aServerKeepsItsId() = runBlocking {
        val group = SubscriptionGroup("News", listOf("a", "b"), 0, "17")
        val server = Server(group)
        val shown = YtGroupEdit(server).save(group, "World", listOf("a", "c"), listOf(group))
        assertEquals(setOf("17"), server.stored.keys)
        assertEquals("World", server.stored["17"]!!.name)
        assertEquals(listOf("a", "c"), server.stored["17"]!!.channels.sorted())
        assertEquals("17", shown.single().id)
    }

    @Test
    fun aNameBelongsToOneGroup() {
        val shown = listOf(news, music)
        assertTrue(YtGroupEdit.nameTaken("Music", news, shown))
        assertTrue(YtGroupEdit.nameTaken("News", null, shown))
        assertFalse("its own name", YtGroupEdit.nameTaken("News", news, shown))
        assertFalse(YtGroupEdit.nameTaken("Sport", news, shown))
    }
}
