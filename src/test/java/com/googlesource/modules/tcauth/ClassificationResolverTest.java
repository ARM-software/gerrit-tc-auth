/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.CachedProjectConfig;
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

  @Test
  public void reusesLocalAssignmentsButResolvesCurrentHierarchyEveryTime() {
    ProjectCache cache = mock(ProjectCache.class);
    AllProjectsName root = new AllProjectsName("All-Projects");
    Project.NameKey parent = Project.nameKey("parent");
    Project.NameKey other = Project.nameKey("other");
    Project.NameKey child = Project.nameKey("child");
    state(cache, root, null, new String[] {"root"}, new String[0]);
    state(cache, parent, root, new String[] {"old"}, new String[0]);
    state(cache, other, root, new String[] {"other"}, new String[0]);
    state(cache, child, parent, new String[] {"child"}, new String[0]);
    ProjectState firstChild = cache.get(child).get();
    PluginConfig firstConfig = firstChild.getPluginConfig("trade-compliance");
    CachedProjectConfig cachedConfig = firstChild.getConfig();
    Project childProject = firstChild.getProject();
    ProjectState anotherWrapper = mock(ProjectState.class);
    when(anotherWrapper.getConfig()).thenReturn(cachedConfig);
    when(anotherWrapper.getProject()).thenReturn(childProject);
    when(anotherWrapper.getPluginConfig("trade-compliance")).thenReturn(firstConfig);
    ClassificationResolver resolver = new ClassificationResolver(cache, root);

    assertThat(resolver.resolve(child).get()).containsExactly("root", "old", "child");
    when(cache.get(child)).thenReturn(Optional.of(anotherWrapper));
    assertThat(resolver.resolve(child).get()).containsExactly("root", "old", "child");
    verify(firstConfig, times(1)).getStringList("classification");
    verify(firstConfig, times(1)).getStringList("removeInheritedClassification");

    state(cache, parent, root, new String[] {"new"}, new String[0]);
    assertThat(resolver.resolve(child).get()).containsExactly("root", "new", "child");
    state(cache, child, other, new String[] {"child"}, new String[0]);
    assertThat(resolver.resolve(child).get()).containsExactly("root", "other", "child");
    when(cache.get(other)).thenReturn(Optional.empty());
    assertThat(resolver.resolve(child)).isEmpty();
  }

  @Test
  public void failedLocalReadIsNotCached() {
    ProjectCache cache = mock(ProjectCache.class);
    AllProjectsName root = new AllProjectsName("All-Projects");
    state(cache, root, null, new String[] {"valid"}, new String[0]);
    ProjectState first = cache.get(root).get();
    CachedProjectConfig cachedConfig = first.getConfig();
    PluginConfig config = first.getPluginConfig("trade-compliance");
    when(config.getStringList("classification"))
        .thenThrow(new IllegalStateException("transient read failure"));
    ClassificationResolver resolver = new ClassificationResolver(cache, root);
    assertThat(resolver.resolve(root)).isEmpty();
    ProjectState retry = mock(ProjectState.class);
    PluginConfig retryConfig = mock(PluginConfig.class);
    when(retry.getConfig()).thenReturn(cachedConfig);
    when(retry.getPluginConfig("trade-compliance")).thenReturn(retryConfig);
    when(retryConfig.getStringList("classification")).thenReturn(new String[] {"valid"});
    when(retryConfig.getStringList("removeInheritedClassification")).thenReturn(new String[0]);
    when(cache.get(root)).thenReturn(Optional.of(retry));
    assertThat(resolver.resolve(root).get()).containsExactly("valid");
  }

  private static void state(
      ProjectCache cache,
      Project.NameKey name,
      Project.NameKey parent,
      String[] additions,
      String[] removals) {
    ProjectState state = mock(ProjectState.class);
    CachedProjectConfig cachedConfig = mock(CachedProjectConfig.class);
    when(state.getConfig()).thenReturn(cachedConfig);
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
