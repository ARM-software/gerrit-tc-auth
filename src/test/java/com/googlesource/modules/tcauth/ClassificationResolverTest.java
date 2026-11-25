/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import java.util.Optional;
import org.junit.Test;

public class ClassificationResolverTest {
  @Test
  public void inheritanceAppliesRemovalsBeforeAdditionsAndRejectsMissingParents() {
    ProjectCache cache = mock(ProjectCache.class);
    AllProjectsName root = new AllProjectsName("All-Projects");
    Project.NameKey parent = Project.nameKey("parent");
    Project.NameKey child = Project.nameKey("child");
    state(cache, root, null, new String[] {"A", "B"}, new String[0]);
    state(cache, parent, root, new String[] {"C"}, new String[] {"A"});
    state(cache, child, parent, new String[] {"A"}, new String[] {"B"});
    ClassificationResolver resolver = new ClassificationResolver(cache, root);
    assertThat(resolver.resolve(child).get()).containsExactly("A", "C");
    when(cache.get(parent)).thenReturn(Optional.empty());
    assertThat(resolver.resolve(child)).isEmpty();
  }

  private static void state(
      ProjectCache cache,
      Project.NameKey name,
      Project.NameKey parent,
      String[] additions,
      String[] removals) {
    ProjectState state = mock(ProjectState.class);
    Project project = mock(Project.class);
    PluginConfig config = mock(PluginConfig.class);
    when(cache.get(name)).thenReturn(Optional.of(state));
    when(state.getProject()).thenReturn(project);
    when(project.getParent()).thenReturn(parent);
    when(state.getPluginConfig("trade-compliance")).thenReturn(config);
    when(config.getStringList("classification")).thenReturn(additions);
    when(config.getStringList("removeInheritedClassification")).thenReturn(removals);
  }
}
