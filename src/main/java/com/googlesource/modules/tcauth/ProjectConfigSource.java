/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.common.cache.LoadingCache;
import com.google.common.flogger.FluentLogger;
import com.google.gerrit.entities.CachedProjectConfig;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectCacheImpl;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Binding;
import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import com.google.inject.name.Names;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/** Selects the stock cache only when Gerrit's exact implementation and binding are present. */
final class ProjectConfigSource {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final Key<LoadingCache<Project.NameKey, Optional<CachedProjectConfig>>> CACHE_KEY =
      Key.get(
          new TypeLiteral<LoadingCache<Project.NameKey, Optional<CachedProjectConfig>>>() {},
          Names.named(ProjectCacheImpl.CACHE_NAME));
  private static final Key<ProjectState.Factory> FACTORY_KEY = Key.get(ProjectState.Factory.class);

  record View(CachedProjectConfig config, ProjectState state) {
    Project.NameKey parent() {
      return (state == null ? config.getProject() : state.getProject()).getParent();
    }
  }

  private final ProjectCache projects;
  private final ProjectState.Factory states;
  private final LoadingCache<Project.NameKey, Optional<CachedProjectConfig>> stockCache;

  @Inject
  ProjectConfigSource(ProjectCache projects, Injector injector) {
    this.projects = projects;
    Binding<LoadingCache<Project.NameKey, Optional<CachedProjectConfig>>> cacheBinding =
        injector.getExistingBinding(CACHE_KEY);
    Binding<ProjectState.Factory> factoryBinding = injector.getExistingBinding(FACTORY_KEY);
    if (canUseStockCache(projects.getClass(), cacheBinding, factoryBinding)) {
      this.stockCache = cacheBinding.getProvider().get();
      this.states = factoryBinding.getProvider().get();
      logger.atFine().log("Using stock Gerrit project configuration cache");
    } else {
      this.stockCache = null;
      this.states = null;
      logger.atFine().log("Using ProjectCache interface for project configuration");
    }
  }

  ProjectConfigSource(
      ProjectCache projects,
      ProjectState.Factory states,
      LoadingCache<Project.NameKey, Optional<CachedProjectConfig>> stockCache) {
    this.projects = projects;
    this.states = states;
    this.stockCache = stockCache;
  }

  static ProjectConfigSource fallback(ProjectCache projects) {
    return new ProjectConfigSource(projects, null, null);
  }

  static boolean canUseStockCache(
      Class<?> implementation,
      Binding<LoadingCache<Project.NameKey, Optional<CachedProjectConfig>>> binding,
      Binding<ProjectState.Factory> factoryBinding) {
    return implementation == ProjectCacheImpl.class && binding != null && factoryBinding != null;
  }

  Optional<View> get(Project.NameKey name) {
    if (stockCache == null) {
      return projects.get(name).map(state -> new View(state.getConfig(), state));
    }
    try {
      return stockCache.get(name).map(config -> new View(config, null));
    } catch (ExecutionException e) {
      if (e.getCause() instanceof CancellationException) {
        throw (CancellationException) e.getCause();
      }
      throw new IllegalStateException("Project cache lookup failed", e);
    } catch (RuntimeException e) {
      if (e.getCause() instanceof CancellationException) {
        throw (CancellationException) e.getCause();
      }
      throw e;
    }
  }

  ProjectState state(View view) {
    return view.state() != null ? view.state() : states.create(view.config());
  }
}
