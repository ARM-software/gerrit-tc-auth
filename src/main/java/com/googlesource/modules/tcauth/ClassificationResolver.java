/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** Resolves local assignments without relying on Gerrit's cycle-tolerant hierarchy iterator. */
public final class ClassificationResolver {
  private final ProjectCache projects;
  private final AllProjectsName root;

  @Inject
  ClassificationResolver(ProjectCache projects, AllProjectsName root) {
    this.projects = projects;
    this.root = root;
  }

  public Optional<Set<String>> resolve(Project.NameKey project) {
    try {
      List<ProjectState> chain = new ArrayList<>();
      Set<Project.NameKey> seen = new HashSet<>();
      Project.NameKey name = project;
      while (true) {
        if (!seen.add(name)) return Optional.empty();
        Optional<ProjectState> state = projects.get(name);
        if (state.isEmpty()) return Optional.empty();
        chain.add(state.get());
        if (name.equals(root)) break;
        name = state.get().getProject().getParent();
        if (name == null) name = root;
      }
      Collections.reverse(chain);
      Set<String> result = new LinkedHashSet<>();
      for (ProjectState state : chain) {
        var config = state.getPluginConfig("trade-compliance");
        for (String id : config.getStringList("removeInheritedClassification")) {
          if (id.isEmpty()) return Optional.empty();
          result.remove(id);
        }
        for (String id : config.getStringList("classification")) {
          if (id.isEmpty()) return Optional.empty();
          result.add(id);
        }
      }
      return Optional.of(Collections.unmodifiableSet(result));
    } catch (CancellationException e) {
      throw e;
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }
}
