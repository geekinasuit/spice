package com.squareup.spice.model

import com.google.common.truth.Truth.assertThat
import com.squareup.spice.builders.ExternalWorkspaceDocumentBuilder
import com.squareup.spice.model.Node.ExternalNode
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ExternalResolverTest {
  private val resolver = ExternalResolver(
    externals {
      workspace("maven").ofType("maven") {
        artifacts {
          "junit:junit:4.13" {}
          "com.google.truth:truth:1.0" {}
          "com.google.truth.extensions:truth-java8-extension:1.0" {}
          "com.squareup:foo:1.0" {}
          "com.squareup:foo-bar:1.0" {}
        }
      }
      workspace("blah").ofType("maven") {
        artifacts { "a.b:c:2" {} }
      }
    }
  )

  @Test fun isExternalAddress() {
    assertThat(ExternalResolver.isExternalAddress("maven://junit")).isTrue()
    assertThat(ExternalResolver.isExternalAddress("/foo/bar")).isFalse()
    assertThat(ExternalResolver.isExternalAddress("/foo/bar:main:unit")).isFalse()
    assertThat(ExternalResolver.isExternalAddress("foo/bar")).isFalse()
    // A local-looking address is never external, even if it contains "://".
    assertThat(ExternalResolver.isExternalAddress("/a://b")).isFalse()
  }

  @Test fun duplicateWorkspaceNamesAreRejected() {
    val e = assertThrows(InvalidGraph::class.java) {
      ExternalResolver(
        externals {
          workspace("maven").ofType("maven") { artifacts { "lib:lib:1" {} } }
          workspace("maven").ofType("maven") { artifacts { "lib:lib:2" {} } }
          workspace("other").ofType("maven") {}
        }
      )
    }
    assertThat(e).hasMessageThat().contains("maven")
    assertThat(e).hasMessageThat().doesNotContain("other")
  }

  @Test fun exactVersionedKey() {
    assertThat(resolver.resolve("maven://junit:junit:4.13"))
      .isEqualTo(ExternalNode("maven://junit:junit:4.13"))
  }

  @Test fun versionlessAddressMatchesVersionedKey() {
    assertThat(resolver.resolve("maven://com.google.truth:truth"))
      .isEqualTo(ExternalNode("maven://com.google.truth:truth"))
  }

  @Test fun groupOnlyAddressMatchesSingleArtifactInGroup() {
    // Address identity is the string as written, not the matched key.
    assertThat(resolver.resolve("maven://junit").address).isEqualTo("maven://junit")
    // Prefix matching is on a ':' boundary, so this doesn't also match truth-java8-extension's
    // group "com.google.truth.extensions".
    assertThat(resolver.resolve("maven://com.google.truth").address)
      .isEqualTo("maven://com.google.truth")
  }

  @Test fun prefixMustEndOnSegmentBoundary() {
    // "com.squareup:foo" is a prefix of "com.squareup:foo-bar:1.0" but not on a ':' boundary.
    assertThat(resolver.resolve("maven://com.squareup:foo").address)
      .isEqualTo("maven://com.squareup:foo")
    assertThrows(NoSuchAddress::class.java) { resolver.resolve("maven://com.squareup:fo") }
  }

  @Test fun ambiguousAddress() {
    val e = assertThrows(InvalidAddress::class.java) { resolver.resolve("maven://com.squareup") }
    assertThat(e).hasMessageThat().contains("maven://com.squareup")
    assertThat(e).hasMessageThat().contains("com.squareup:foo:1.0")
    assertThat(e).hasMessageThat().contains("com.squareup:foo-bar:1.0")
  }

  @Test fun undeclaredArtifact() {
    val e = assertThrows(NoSuchAddress::class.java) { resolver.resolve("maven://org.nope:nope") }
    assertThat(e.address).isEqualTo("maven://org.nope:nope")
  }

  @Test fun undeclaredWorkspace() {
    val e = assertThrows(InvalidAddress::class.java) { resolver.resolve("nope://junit") }
    assertThat(e.address).isEqualTo("nope://junit")
  }

  @Test fun workspaceIsSelectedByNameNotType() {
    assertThat(resolver.resolve("blah://a.b:c").address).isEqualTo("blah://a.b:c")
    assertThrows(NoSuchAddress::class.java) { resolver.resolve("blah://junit") }
  }

  @Test fun successfulResolutionsAreCached() {
    assertThat(resolver.resolve("maven://junit")).isSameInstanceAs(resolver.resolve("maven://junit"))
    // Failures aren't cached as successes.
    assertThrows(NoSuchAddress::class.java) { resolver.resolve("maven://org.nope:nope") }
    assertThrows(NoSuchAddress::class.java) { resolver.resolve("maven://org.nope:nope") }
  }

  @Test fun emptyRemainder() {
    assertThrows(InvalidAddress::class.java) { resolver.resolve("maven://") }
  }

  @Test fun notAnExternalAddress() {
    assertThrows(InvalidAddress::class.java) { resolver.resolve("/foo/bar") }
  }

  private fun externals(
    config: ExternalWorkspaceDocumentBuilder.Scope.() -> Unit
  ): List<ExternalWorkspaceDocument> =
    mutableListOf<ExternalWorkspaceDocument>().also { docs ->
      ExternalWorkspaceDocumentBuilder.Scope { docs.add(it) }.apply(config)
    }
}
