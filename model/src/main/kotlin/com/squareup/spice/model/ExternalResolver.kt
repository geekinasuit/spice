package com.squareup.spice.model

import com.squareup.spice.model.Node.ExternalNode

/**
 * Resolves external addresses (`<name>://<rest>`) against a workspace's declared external
 * workspaces ([WorkspaceDocument.external]).
 *
 * `<name>` selects the external workspace by its [ExternalWorkspaceDocument.name] (not its type).
 * `<rest>` matches a declared artifact key if the key equals `<rest>`, or begins with `<rest>`
 * followed by `:`. This lets a versionless reference such as `maven://junit:junit` (or even
 * `maven://junit`) match a versioned declaration such as `junit:junit:4.13`, keeping versions in
 * the workspace rather than in every module. Matching is purely textual; no build-system-specific
 * coordinate parsing is done.
 *
 * Resolution only validates an address. The returned [ExternalNode] keeps the address exactly as
 * given, because dependency edges and reverse-dependency indexes are keyed on that string.
 *
 * Resolved nodes are shallow: they carry no outgoing dependency edges.
 */
class ExternalResolver(external: List<ExternalWorkspaceDocument>) {
  private val workspaces: Map<String, ExternalWorkspaceDocument> = external.associateBy { it.name }

  /**
   * Returns the [ExternalNode] for [address].
   *
   * @throws InvalidAddress if [address] is not an external address, names no declared external
   *   workspace, has nothing after the `://`, or matches more than one declared artifact.
   * @throws NoSuchAddress if the external workspace is declared but no artifact matches.
   */
  fun resolve(address: String): ExternalNode {
    val separator = address.indexOf(SCHEME_SEPARATOR)
    if (separator <= 0) throw InvalidAddress(address, "not an external address")
    val name = address.substring(0, separator)
    val rest = address.substring(separator + SCHEME_SEPARATOR.length)
    if (rest.isEmpty()) throw InvalidAddress(address, "no artifact given")
    val workspace = workspaces[name]
      ?: throw InvalidAddress(address, "no external workspace named \"$name\"")
    val matches = workspace.artifacts.keys.filter { it == rest || it.startsWith("$rest:") }
    return when (matches.size) {
      0 -> throw NoSuchAddress(address)
      1 -> ExternalNode(address)
      else -> throw InvalidAddress(address, "ambiguous, matches ${matches.joinToString()}")
    }
  }

  companion object {
    private const val SCHEME_SEPARATOR = "://"

    /** True if [address] has the `<name>://` form of an external address. */
    fun isExternalAddress(address: String): Boolean = address.indexOf(SCHEME_SEPARATOR) > 0
  }
}
