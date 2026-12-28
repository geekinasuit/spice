package com.squareup.spice.model

import com.squareup.spice.model.Node.ExternalNode
import java.util.concurrent.ConcurrentHashMap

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
 * given, because dependency edges and reverse-dependency indexes are keyed on that string. As a
 * consequence, two spellings that match the same artifact (`maven://junit` and
 * `maven://junit:junit`) are distinct nodes, and reverse dependencies of one don't include edges
 * written with the other.
 *
 * Resolved nodes are shallow: they carry no outgoing dependency edges.
 *
 * Successful resolutions are cached; instances are safe to share between threads.
 *
 * @throws InvalidGraph if two external workspaces share a name, since an address could not say
 *   which one it means.
 */
class ExternalResolver(external: List<ExternalWorkspaceDocument>) {
  private val workspaces: Map<String, ExternalWorkspaceDocument> = run {
    val duplicates = external.groupBy { it.name }.filterValues { it.size > 1 }.keys
    if (duplicates.isNotEmpty()) {
      throw InvalidGraph("Duplicate external workspace names: ${duplicates.joinToString()}")
    }
    external.associateBy { it.name }
  }
  private val resolved = ConcurrentHashMap<String, ExternalNode>()

  /**
   * Returns the [ExternalNode] for [address].
   *
   * @throws InvalidAddress if [address] is not an external address, names no declared external
   *   workspace, has nothing after the `://`, or matches more than one declared artifact.
   * @throws NoSuchAddress if the external workspace is declared but no artifact matches.
   */
  fun resolve(address: String): ExternalNode =
    resolved[address] ?: doResolve(address).also { resolved[address] = it }

  private fun doResolve(address: String): ExternalNode {
    val separator = address.indexOf(SCHEME_SEPARATOR)
    if (separator <= 0) throw InvalidAddress(address, "not an external address")
    val name = address.substring(0, separator)
    val rest = address.substring(separator + SCHEME_SEPARATOR.length)
    if (rest.isEmpty()) throw InvalidAddress(address, "no artifact given")
    val workspace = workspaces[name]
      ?: throw InvalidAddress(address, "no external workspace named \"$name\"")
    val prefix = "$rest:"
    val matches = workspace.artifacts.keys.filter { it == rest || it.startsWith(prefix) }
    return when (matches.size) {
      0 -> throw NoSuchAddress(address)
      1 -> ExternalNode(address)
      else -> throw InvalidAddress(address, "ambiguous, matches ${matches.joinToString()}")
    }
  }

  companion object {
    private const val SCHEME_SEPARATOR = "://"

    /**
     * True if [address] has the `<name>://` form of an external address. Addresses starting with
     * `/` are local, whatever they contain.
     */
    fun isExternalAddress(address: String): Boolean =
      !address.startsWith('/') && address.indexOf(SCHEME_SEPARATOR) > 0
  }
}
