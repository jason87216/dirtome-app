package org.dirtome.core

data class MediaSnapshot(
    val path: String,
    val row: Long,
    val generation: Long,
    val fileKey: String,
    val bytes: Long,
    val modified: Long,
)

fun canRequestMedia(
    root: String,
    current: MediaSnapshot,
    selected: MediaSnapshot,
    match: Match,
    action: Mutation,
    enabled: Permissions,
    confirmations: Int,
): Boolean {
    val needed =
        when (action) {
            Mutation.TRASH -> 1
            Mutation.ERASE -> 2
            else -> return false
        }
    return confirmations == needed &&
        current == selected &&
        canOfferMedia(root, current, match, action, enabled)
}

fun canOfferMedia(
    root: String,
    current: MediaSnapshot,
    match: Match,
    action: Mutation,
    enabled: Permissions,
): Boolean {
    if (
        current.fileKey.isBlank() ||
            current.row <= 0 ||
            current.generation < 0 ||
            current.bytes < 0 ||
            current.modified <= 0
    )
        return false
    if (current.path.removePrefix("$root/").substringBefore('/').equals("Android", true))
        return false
    if (action != Mutation.TRASH && action != Mutation.ERASE) return false
    if (
        match.reason !in
            setOf(
                "NO_RULE",
                "AUTO_REBUILD",
                "MANUAL_REBUILD",
                "NOT_RECOVERABLE",
                "RECOVERABLE_USER_DATA",
                "CONTRADICTORY_FACTS",
                "INSUFFICIENT_FACTS",
            )
    )
        return false
    return allowMutation(root, Target(current.path, match), action, enabled)
}
