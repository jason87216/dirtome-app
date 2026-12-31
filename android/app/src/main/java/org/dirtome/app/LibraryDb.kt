package org.dirtome.app

import androidx.room.*
import org.dirtome.core.Library

typealias Entry = org.dirtome.core.Entry

@Entity(tableName = "items")
data class Item(@PrimaryKey val id: String, val name: String, val directory: Boolean)

@Entity(tableName = "user_notes")
data class Note(@PrimaryKey val id: String, val note: String, val tags: String)

@Entity(tableName = "ai_records")
data class Answer(@PrimaryKey val id: String, val ai: String, val updated: Long)

@Entity(tableName = "favorites") data class Favorite(@PrimaryKey val id: String)

@Entity(tableName = "visited", indices = [Index("parent")])
data class Visited(
    @PrimaryKey val id: String,
    val parent: String,
    val name: String,
    val directory: Boolean,
)

@Dao
abstract class LibraryDao : Library {
    @Query("DELETE FROM visited WHERE parent=:parent") abstract fun forgetFolder(parent: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun insertVisited(rows: List<Visited>)

    @Query("SELECT * FROM visited ORDER BY rowid DESC LIMIT 5000")
    abstract fun visited(): List<Visited>

    @Query(
        "DELETE FROM visited WHERE rowid NOT IN (SELECT rowid FROM visited ORDER BY rowid DESC LIMIT 5000)"
    )
    abstract fun trimHistory()

    @Query("DELETE FROM visited") abstract fun clearHistory()

    @Transaction
    open fun rememberFolder(parent: String, rows: List<Entry>) {
        forgetFolder(parent)
        insertVisited(rows.take(5000).map { Visited(it.id, parent, it.name, it.directory) })
        trimHistory()
    }

    fun history() = visited().map { Entry(it.id, it.name, it.directory) }

    @Query("SELECT directory FROM items WHERE id=:id") abstract fun storedType(id: String): Boolean?

    @Upsert abstract fun putItem(item: Item)

    @Upsert abstract fun putNote(note: Note)

    @Upsert abstract fun putAnswer(answer: Answer)

    @Upsert abstract fun putFavorite(favorite: Favorite)

    @Query("DELETE FROM user_notes WHERE id=:id") abstract fun removeNote(id: String)

    @Query("DELETE FROM favorites WHERE id=:id") abstract fun unstar(id: String)

    @Query("DELETE FROM ai_records WHERE id=:id") abstract fun removeAnswer(id: String)

    @Query(
        """DELETE FROM items WHERE id=:id AND id NOT IN (SELECT id FROM user_notes)
        AND id NOT IN (SELECT id FROM favorites) AND id NOT IN (SELECT id FROM ai_records)"""
    )
    abstract fun prune(id: String)

    @Query(
        """SELECT i.*, '' AS description, 'white' AS light,
        IFNULL(n.note,'') AS note, IFNULL(n.tags,'') AS tags,
        IFNULL(a.ai,'') AS ai, f.id IS NOT NULL AS favorite
        FROM items i LEFT JOIN user_notes n USING(id)
        LEFT JOIN ai_records a USING(id) LEFT JOIN favorites f USING(id)
        ORDER BY name COLLATE NOCASE"""
    )
    abstract override fun entries(): List<Entry>

    override fun note(item: Entry) {
        if (item.note.isBlank() && item.tags.isBlank()) removeNote(item.id)
        else putNote(Note(item.id, item.note, item.tags))
    }

    override fun favorite(item: Entry) {
        if (item.favorite) putFavorite(Favorite(item.id)) else unstar(item.id)
    }

    override fun answer(item: Entry) {
        if (item.ai.isBlank()) removeAnswer(item.id)
        else putAnswer(Answer(item.id, item.ai, System.currentTimeMillis()))
    }

    @Query("UPDATE items SET id=:dest, name=:name WHERE id=:source")
    abstract fun moveItem(source: String, dest: String, name: String): Int

    @Query("UPDATE ai_records SET id=:dest WHERE id=:source")
    abstract fun moveAnswer(source: String, dest: String)

    @Query("UPDATE user_notes SET id=:dest WHERE id=:source")
    abstract fun moveNote(source: String, dest: String)

    @Query("UPDATE favorites SET id=:dest WHERE id=:source")
    abstract fun moveFavorite(source: String, dest: String)

    @Query("DELETE FROM visited WHERE id=:id") abstract fun forgetEntry(id: String)

    /** Move only the annotations. Resolve all collisions before the first write. */
    @Transaction
    open fun rebind(before: Entry, target: Entry) {
        require(before.directory == target.directory && before.id != target.id)
        require(!target.id.startsWith(before.id + "/") && !before.id.startsWith(target.id + "/"))
        val index = entries().associateBy { it.id }
        require(index[before.id]?.directory == before.directory)
        val affected =
            index.values.filter {
                it.id == before.id || before.directory && it.id.startsWith(before.id + "/")
            }
        val changes = affected.associateWith { target.id + it.id.removePrefix(before.id) }
        require(changes.values.none { it in index })
        for ((old, dest) in changes) {
            val name = if (old.id == before.id) target.name else old.name
            check(moveItem(old.id, dest, name) == 1)
            moveAnswer(old.id, dest)
            moveNote(old.id, dest)
            moveFavorite(old.id, dest)
            forgetEntry(old.id)
        }
    }

    @Transaction
    open fun update(before: Entry, after: Entry) {
        val type = storedType(after.id)
        require(type == null || type == after.directory) {
            "Location now refers to a different type"
        }
        putItem(Item(after.id, after.name, after.directory))
        org.dirtome.core.saveChanges(this, before, after)
        prune(after.id)
    }
}

@Database(
    entities = [Visited::class, Item::class, Note::class, Answer::class, Favorite::class],
    version = 1,
    exportSchema = false,
)
abstract class LibraryDb : RoomDatabase() {
    abstract fun library(): LibraryDao
}
