package org.dirtome.core

enum class Mutation {
    MOVE,
    OVERWRITE,
    TRASH,
    ERASE,
}

data class Permissions(
    val restricted: Boolean = false,
    val delete: Boolean = false,
    val permanent: Boolean = false,
)

data class Target(
    val path: String,
    val match: Match,
    val restricted: Boolean = false,
    val link: Boolean = false,
    val verified: Boolean = true,
    val checkedContents: Boolean = true,
    val protectedChild: Boolean = false,
)

fun allowMutation(root: String, target: Target, op: Mutation, permissions: Permissions): Boolean {
    val path = target.path
    if (!root.startsWith("/") || root == "/" || !path.startsWith("$root/")) return false
    if (
        path.drop(1).split('/').any {
            it.isBlank() || it.trim() != it || childPath("/", it) == null
        }
    )
        return false
    if (!target.verified || !target.checkedContents || target.link || target.protectedChild)
        return false
    if (target.match.light !in setOf("green", "yellow", "white")) return false
    if (
        target.match.reason in
            setOf(
                "CONDITION_UNREADABLE",
                "FAIL_CLOSED_RULE",
                "REPARSE_SKIPPED",
                "INVALID_PATH",
                "HARD_PROTECTED",
            )
    )
        return false
    if (target.restricted && !permissions.restricted) return false
    return when (op) {
        Mutation.TRASH -> permissions.delete
        Mutation.ERASE -> permissions.delete && permissions.permanent
        Mutation.MOVE,
        Mutation.OVERWRITE -> true
    }
}
