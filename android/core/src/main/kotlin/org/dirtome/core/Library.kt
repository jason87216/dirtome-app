package org.dirtome.core

data class Entry(
    val id: String,
    val name: String,
    val directory: Boolean,
    val description: String = "",
    val light: String = "white",
    val note: String = "",
    val tags: String = "",
    val favorite: Boolean = false,
    val ai: String = "",
)

interface Library {
    fun entries(): List<Entry>

    fun note(item: Entry)

    fun answer(item: Entry)

    fun favorite(item: Entry)
}

fun saveChanges(library: Library, before: Entry, after: Entry) {
    require(before.id == after.id && before.directory == after.directory)
    if (before.note != after.note || before.tags != after.tags) library.note(after)
    if (before.favorite != after.favorite) library.favorite(after)
    if (before.ai != after.ai) library.answer(after)
}
