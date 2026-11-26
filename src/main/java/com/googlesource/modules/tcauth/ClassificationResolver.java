/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.common.cache.CacheBuilder;
import com.google.gerrit.entities.CachedProjectConfig;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentMap;

/** Resolves local assignments without relying on Gerrit's cycle-tolerant hierarchy iterator. */
@Singleton
public final class ClassificationResolver {
  private final ProjectConfigSource projects;
  private final AllProjectsName root;
  // ProjectCache creates new ProjectState wrappers but retains the immutable config identity.
  private final ConcurrentMap<CachedProjectConfig, LocalAssignments> assignments =
      CacheBuilder.newBuilder().weakKeys().<CachedProjectConfig, LocalAssignments>build().asMap();

  private record Effective(Set<String> parent, Set<String> result) {}

  private static final class LocalAssignments {
    private final List<String> additions;
    private final List<String> removals;
    private volatile Effective effective;

    LocalAssignments(List<String> additions, List<String> removals) {
      this.additions = additions;
      this.removals = removals;
    }

    Set<String> apply(Set<String> parent) {
      if (additions.isEmpty() && removals.isEmpty()) return parent;
      Effective cached = effective;
      if (cached != null && cached.parent() == parent) return cached.result();
      Set<String> result = new LinkedHashSet<>(parent);
      result.removeAll(removals);
      result.addAll(additions);
      Set<String> immutable = Collections.unmodifiableSet(result);
      effective = new Effective(parent, immutable);
      return immutable;
    }
  }

  @Inject
  ClassificationResolver(ProjectConfigSource projects, AllProjectsName root) {
    this.projects = projects;
    this.root = root;
  }

  ClassificationResolver(ProjectCache projects, AllProjectsName root) {
    this(ProjectConfigSource.fallback(projects), root);
  }

  public Optional<Set<String>> resolve(Project.NameKey project) {
    try {
      List<ProjectConfigSource.View> chain = new ArrayList<>();
      Set<Project.NameKey> seen = new HashSet<>();
      Project.NameKey name = project;
      while (true) {
        if (!seen.add(name)) return Optional.empty();
        Optional<ProjectConfigSource.View> view = projects.get(name);
        if (view.isEmpty()) return Optional.empty();
        chain.add(view.get());
        if (name.equals(root)) break;
        name = view.get().parent();
        if (name == null) name = root;
      }
      Collections.reverse(chain);
      Set<String> result = Set.of();
      for (ProjectConfigSource.View view : chain) {
        CachedProjectConfig config = view.config();
        LocalAssignments local = assignments.get(config);
        if (local == null) {
          local = assignments.computeIfAbsent(config, unused -> readLocal(projects.state(view)));
        }
        result = local.apply(result);
      }
      return Optional.of(result);
    } catch (CancellationException e) {
      throw e;
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private static LocalAssignments readLocal(ProjectState state) {
    var config = state.getPluginConfig("trade-compliance");
    List<String> additions = List.of(config.getStringList("classification"));
    List<String> removals = List.of(config.getStringList("removeInheritedClassification"));
    if (additions.contains("") || removals.contains("")) {
      throw new IllegalArgumentException("Empty classification ID");
    }
    return new LocalAssignments(additions, removals);
  }
}
