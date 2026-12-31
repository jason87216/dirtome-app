package org.dirtome.core

private fun segment(name: String) =
    name.isNotEmpty() &&
        name != "." &&
        name != ".." &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }

fun childPath(parent: String, name: String): String? =
    if (segment(name)) parent.trimEnd('/') + "/" + name else null

// Only used for Android's local ExternalStorageProvider, never arbitrary providers.
fun documentPath(id: String, root: String): String? {
    if (!id.startsWith("primary:")) return null
    val relative = id.substringAfter(':')
    if (relative.isEmpty()) return root
    if (!relative.split('/').all(::segment)) return null
    return "$root/$relative"
}

fun directChild(parent: String, child: String): Boolean {
    val prefix = if (parent.endsWith(':')) parent else "$parent/"
    return child.startsWith(prefix) && segment(child.substring(prefix.length))
}
