package com.squareup.spice.model

import com.google.common.truth.Truth.assertThat
import com.squareup.spice.builders.module
import com.squareup.spice.builders.workspaceDocument
import com.squareup.spice.model.FindResult.GeneralFindResult
import com.squareup.spice.model.FindResult.TestFindResult
import com.squareup.spice.model.FindResult.VariantFindResult
import com.squareup.spice.model.Node.ExternalNode
import com.squareup.spice.model.Node.ModuleNode
import com.squareup.spice.model.traversal.DepsCollector
import com.squareup.spice.model.validation.DependencyCycleValidator
import com.squareup.spice.model.validation.GraphCompletenessValidator
import com.squareup.spice.test.FakeWorkspace
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FakeWorkspaceTest {
  val wsDoc = workspaceDocument("fake") {
    definitions {
      namespace = ""
      tools { ToolDefinition("kotlin") }
      variants {
        "main" {
          srcs = listOf("src/main/java")
          tools { uses("java") }
          tests { "unit" { srcs = listOf("src/test/java") } }
        }
      }
    }
  }

  @Test fun simple() {
    val ws: Workspace = FakeWorkspace(
      wsDoc,
      ModuleNode("/a", module {}),
      ModuleNode("/b", module { variants { "main" { deps { add("/a") } } } }),
      ModuleNode("/c", module { variants { "main" { deps { add("/b") } } } }),
      ModuleNode("/d", module { variants { "main" { deps { add("/a") } } } }),
      ModuleNode("/e", module { variants { "main" { deps { add("/c", "/b") } } } })
    )

    val slice = ws.slice("main")
    assertThat(ws.nodeAt("/b").address).isEqualTo("/b")
    assertThat(slice.dependenciesOf("/c").map { it.target }).isEqualTo(listOf("/b"))
    assertThat(slice.dependenciesOn("/c").map { it.target }).isEqualTo(listOf("/e"))
    ws.validate(listOf(GraphCompletenessValidator, DependencyCycleValidator))
  }

  @Test fun duplicateAddresses() {
    val t = assertThrows(IllegalArgumentException::class.java) {
      FakeWorkspace(
        wsDoc,
        ModuleNode("/a", module {}),
        ModuleNode("/a", module { variants { "main" { deps { add("/a") } } } })
      )
    }
    assertThat(t).hasMessageThat().isEqualTo("Duplicate addresses added to FakeWorkspace: [/a]")
  }

  @Test fun lookupModules() {
    val ws: Workspace = FakeWorkspace(
      wsDoc,
      ModuleNode("/a", module {}),
      ModuleNode(
        "/d",
        module {
          variants {
            "main" {
              deps { add("/a") }
              tests { "unit" { deps { add("/d") } } }
            }
          }
        }
      )
    )

    ws.validate(listOf(GraphCompletenessValidator, DependencyCycleValidator))
    assertThat(ws.findModule("/q/foo/bar")).isNull()
    assertThat(ws.findModule("/a/foo/bar")!!.address).isEqualTo("/a")
    assertThat(ws.findModule("/d/foo/bar")!!.address).isEqualTo("/d")
    assertThat(ws.findModule("/d/src/main/java/foo/bar")!!.address).isEqualTo("/d")
    assertThat(ws.findModule("/d/src/test/java/foo/bar")!!.address).isEqualTo("/d")
  }

  @Test fun lookupNodes() {
    val ws: Workspace = FakeWorkspace(
      wsDoc,
      ModuleNode("/a", module {}),
      ModuleNode(
        "/d",
        module {
          variants {
            "main" {
              deps { add("/a") }
              tests { "unit" { deps { add("/d") } } }
            }
          }
        }
      )
    )

    ws.validate(listOf(GraphCompletenessValidator, DependencyCycleValidator))
    assertThat(ws.findNode("/q/blah.txt").toList()).isEmpty()
    ws.findNode("/d/blah.txt").toList().only().let { actual ->
      assertThat(actual).isInstanceOf(GeneralFindResult::class.java)
      assertThat(actual.node.address).isEqualTo("/d")
    }
    ws.findNode("/d/src/main/java/some/file.txt").toList().only().let { actual ->
      assertThat(actual).isInstanceOf(VariantFindResult::class.java)
      actual as VariantFindResult
      assertThat(actual.variant)
      assertThat(actual.node.address).isEqualTo("/d")
    }
    ws.findNode("/d/src/test/java/some/file.txt").toList().only().let { actual ->
      assertThat(actual).isInstanceOf(TestFindResult::class.java)
      assertThat(actual.node.address).isEqualTo("/d:main:unit")
    }
  }

  private val wsDocWithExternals = workspaceDocument("fake") {
    definitions {
      namespace = ""
      tools { ToolDefinition("kotlin") }
      variants {
        "main" {
          srcs = listOf("src/main/java")
          tests { "unit" { deps { add("maven://junit") } } }
        }
      }
    }
    external {
      workspace("maven").ofType("maven") {
        artifacts {
          "junit:junit:4.13" {}
          "com.google.truth:truth:1.0" {}
        }
      }
    }
  }

  private fun workspaceWithExternals() = FakeWorkspace(
    wsDocWithExternals,
    ModuleNode("/a", module { variants { "main" { deps { add("maven://com.google.truth:truth") } } } }),
    ModuleNode(
      "/b",
      module {
        variants {
          "main" {
            deps { add("/a", "maven://com.google.truth:truth") }
            tests { "unit" { deps { add("/b") } } }
          }
        }
      }
    )
  )

  @Test fun externalNodeLookup() {
    val ws: Workspace = workspaceWithExternals()
    assertThat(ws.nodeAt("maven://junit")).isEqualTo(ExternalNode("maven://junit"))
    assertThat(ws.slice("main").nodeAt("maven://com.google.truth:truth").address)
      .isEqualTo("maven://com.google.truth:truth")
    assertThrows(NoSuchAddress::class.java) { ws.nodeAt("maven://org.nope:nope") }
    assertThrows(InvalidAddress::class.java) { ws.nodeAt("nope://junit") }
    assertThrows(NoSuchAddress::class.java) { ws.nodeAt("/q") }
    // Same as FileWorkspace: a '/'-prefixed address is local, even if it contains "://".
    assertThrows(NoSuchAddress::class.java) { ws.nodeAt("/a://b") }
  }

  @Test fun externalForwardAndReverseDeps() {
    with(workspaceWithExternals().slice("main")) {
      assertThat(dependenciesOf("/b").map { it.target })
        .containsExactly("/a", "maven://com.google.truth:truth")
      assertThat(dependenciesOf("/a:main:unit").map { it.target }).containsExactly("maven://junit")
      // External nodes are shallow: no outgoing edges.
      assertThat(dependenciesOf("maven://com.google.truth:truth")).isEmpty()
      assertThat(dependenciesOn("maven://com.google.truth:truth").map { it.target })
        .containsExactly("/a", "/b")
      assertThat(dependenciesOn("maven://junit").map { it.target })
        .containsExactly("/a:main:unit", "/b:main:unit")
    }
  }

  @Test fun externalTraversalAndValidation() {
    val ws: Workspace = workspaceWithExternals()
    ws.validate(listOf(GraphCompletenessValidator, DependencyCycleValidator))
    assertThat(ws.nodes.map { it.address }.toList())
      .containsExactly("/a", "/b", "/a:main:unit", "/b:main:unit")
    val slice = ws.slice("main")
    with(DepsCollector()) {
      visit(slice, slice.nodeAt("/b:main:unit"))
      assertThat(deps).containsExactly(
        "/b:main:unit", "/b", "maven://junit", "/a", "maven://com.google.truth:truth"
      )
    }
  }

  @Test fun externalUndeclaredArtifactFailsValidation() {
    val ws: Workspace = FakeWorkspace(
      wsDocWithExternals,
      ModuleNode("/a", module { variants { "main" { deps { add("maven://org.nope:nope") } } } })
    )
    val e = assertThrows(IncompleteGraph::class.java) {
      ws.validate(listOf(GraphCompletenessValidator))
    }
    assertThat(e).hasMessageThat().contains("maven://org.nope:nope")
  }

  @Test fun externalNodesAreNotAcceptedAsWorkspaceNodes() {
    val e = assertThrows(IllegalArgumentException::class.java) {
      FakeWorkspace(wsDocWithExternals, ExternalNode("maven://junit"))
    }
    assertThat(e).hasMessageThat().contains("maven://junit")
  }

  private fun <T> List<T>.only(): T {
    if (size != 1) throw AssertionError("List should have had one element: $this")
    return first()
  }
}
