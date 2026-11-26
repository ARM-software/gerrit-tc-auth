/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.gerrit.entities.CachedProjectConfig;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectCacheImpl;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Binding;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class ProjectConfigSourceTest {
  public interface ExtraInterface {}

  @Test
  public void selectsOnlyExactStockClassAndTypedBinding() {
    @SuppressWarnings("unchecked")
    Binding<LoadingCache<Project.NameKey, Optional<CachedProjectConfig>>> binding =
        mock(Binding.class);
    @SuppressWarnings("unchecked")
    Binding<ProjectState.Factory> factoryBinding = mock(Binding.class);
    assertThat(ProjectConfigSource.canUseStockCache(ProjectCacheImpl.class, binding, factoryBinding))
        .isTrue();
    assertThat(ProjectConfigSource.canUseStockCache(ProjectCache.class, binding, factoryBinding))
        .isFalse();
    ProjectCacheImpl subclass =
        mock(ProjectCacheImpl.class, withSettings().extraInterfaces(ExtraInterface.class));
    assertThat(subclass.getClass()).isNotEqualTo(ProjectCacheImpl.class);
    assertThat(ProjectConfigSource.canUseStockCache(subclass.getClass(), binding, factoryBinding))
        .isFalse();
    assertThat(ProjectConfigSource.canUseStockCache(ProjectCacheImpl.class, null, factoryBinding))
        .isFalse();
    assertThat(ProjectConfigSource.canUseStockCache(ProjectCacheImpl.class, binding, null))
        .isFalse();
  }

  @Test
  public void fallbackReusesStateReturnedByProjectCache() {
    ProjectCache fallback = mock(ProjectCache.class);
    ProjectState state = mock(ProjectState.class);
    CachedProjectConfig config = mock(CachedProjectConfig.class);
    Project.NameKey name = Project.nameKey("custom");
    when(fallback.get(name)).thenReturn(Optional.of(state));
    when(state.getConfig()).thenReturn(config);
    ProjectConfigSource source = ProjectConfigSource.fallback(fallback);
    ProjectConfigSource.View view = source.get(name).get();
    assertThat(view.config()).isSameInstanceAs(config);
    assertThat(source.state(view)).isSameInstanceAs(state);
  }

  @Test
  public void stockPathCreatesWrappersOnlyForNewConfigsAndChecksCurrentHierarchy() throws Exception {
    AtomicReference<Exception> failure = new AtomicReference<>();
    LoadingCache<Project.NameKey, Optional<CachedProjectConfig>> cache =
        CacheBuilder.newBuilder()
            .build(
                new CacheLoader<Project.NameKey, Optional<CachedProjectConfig>>() {
                  @Override
                  public Optional<CachedProjectConfig> load(Project.NameKey key) throws Exception {
                    Exception error = failure.get();
                    if (error != null) throw error;
                    return Optional.empty();
                  }
                });
    ProjectCache fallback = mock(ProjectCache.class);
    ProjectState.Factory factory = mock(ProjectState.Factory.class);
    AllProjectsName root = new AllProjectsName("All-Projects");
    Project.NameKey child = Project.nameKey("child");
    CachedProjectConfig rootConfig = config(cache, factory, root, null, "root");
    CachedProjectConfig childConfig = config(cache, factory, child, root, "child");
    ClassificationResolver resolver =
        new ClassificationResolver(new ProjectConfigSource(fallback, factory, cache), root);
    assertThat(resolver.resolve(child).get()).containsExactly("root", "child");
    assertThat(resolver.resolve(child).get()).containsExactly("root", "child");
    verify(factory, times(1)).create(rootConfig);
    verify(factory, times(1)).create(childConfig);
    verify(fallback, never()).get(child);
    cache.put(root, Optional.empty());
    assertThat(resolver.resolve(child)).isEmpty();
    cache.invalidate(root);
    failure.set(new Exception("unavailable"));
    assertThat(resolver.resolve(child)).isEmpty();
    failure.set(new CancellationException());
    assertThrows(CancellationException.class, () -> resolver.resolve(child));
  }

  private static CachedProjectConfig config(
      LoadingCache<Project.NameKey, Optional<CachedProjectConfig>> cache,
      ProjectState.Factory factory,
      Project.NameKey name,
      Project.NameKey parent,
      String id) {
    CachedProjectConfig config = mock(CachedProjectConfig.class);
    Project project = mock(Project.class);
    ProjectState state = mock(ProjectState.class);
    PluginConfig plugin = mock(PluginConfig.class);
    when(config.getProject()).thenReturn(project);
    when(project.getParent()).thenReturn(parent);
    cache.put(name, Optional.of(config));
    when(factory.create(config)).thenReturn(state);
    when(state.getPluginConfig("trade-compliance")).thenReturn(plugin);
    when(plugin.getStringList("classification")).thenReturn(new String[] {id});
    when(plugin.getStringList("removeInheritedClassification")).thenReturn(new String[0]);
    return config;
  }
}
