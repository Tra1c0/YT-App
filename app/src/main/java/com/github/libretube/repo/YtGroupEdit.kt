package com.github.libretube.repo

import com.github.libretube.db.obj.SubscriptionGroup

/**
 * YT: saves a channel group made or changed in the sheet. Saving a changed one used to make it
 * anew, which on the phone replaces it by an empty one, and then only added what had changed: every
 * channel that stayed was lost at the next start, and a new name left the old group behind.
 */
class YtGroupEdit(private val groups: Groups) {
    /** What a store of channel groups can do, on the phone as on a sync server. */
    interface Groups {
        suspend fun all(): List<SubscriptionGroup>
        suspend fun create(name: String): String
        suspend fun rename(id: String, name: String)
        suspend fun add(id: String, channelId: String)
        suspend fun remove(id: String, channelId: String)
        suspend fun order(ids: List<String>)
    }

    /**
     * Saves [old] (without a name: a new group) as [name] with [channels]. Returns the groups to
     * show, made of the ones on screen ([shown]). It compares with what is stored, not with what
     * was shown, so channels lost earlier come back.
     */
    suspend fun save(old: SubscriptionGroup, name: String, channels: List<String>, shown: List<SubscriptionGroup>): List<SubscriptionGroup> {
        val isNew = old.name.isEmpty()
        var id = when {
            isNew -> groups.create(name)
            old.name != name -> old.id.also { groups.rename(it, name) }
            else -> old.id
        }
        val stored = groups.all()
        // on the phone the name is the id, so a new name is a new id
        val current = stored.firstOrNull { it.id == id } ?: stored.firstOrNull { it.name == name }
        current?.let { id = it.id }
        val before = current?.channels.orEmpty()
        (before - channels.toSet()).forEach { groups.remove(id, it) }
        (channels - before.toSet()).forEach { groups.add(id, it) }

        val saved = SubscriptionGroup(name, channels, old.index, id)
        val next = if (isNew) shown + saved else shown.map { if (it.name == old.name) saved else it }
        groups.order(next.map { it.id })
        return next.mapIndexed { i, group -> group.copy(index = i) }
    }

    companion object {
        /** Whether another group than [old] is called [name] (saving would replace that one). */
        fun nameTaken(name: String, old: SubscriptionGroup?, shown: List<SubscriptionGroup>): Boolean =
            name != old?.name && shown.any { it.name == name }

        /** The groups as [repository] stores them. */
        fun of(repository: UserDataRepository) = YtGroupEdit(object : Groups {
            override suspend fun all() = repository.getSubscriptionGroups()
            override suspend fun create(name: String) = repository.createSubscriptionGroup(name)
            override suspend fun rename(id: String, name: String) = repository.renameSubscriptionGroup(id, name)
            override suspend fun add(id: String, channelId: String) = repository.addToSubscriptionGroup(id, channelId)
            override suspend fun remove(id: String, channelId: String) = repository.removeFromSubscriptionGroup(id, channelId)
            override suspend fun order(ids: List<String>) = repository.orderSubscriptionGroups(ids)
        })
    }
}
