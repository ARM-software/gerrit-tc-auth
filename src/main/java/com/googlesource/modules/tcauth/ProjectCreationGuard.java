/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.project.CreateProjectArgs;
import com.google.gerrit.server.validators.ProjectCreationValidationListener;
import com.google.gerrit.server.validators.ValidationException;
import com.google.inject.Inject;

/** Checks the inherited policy of the prospective parent before creating a project. */
public final class ProjectCreationGuard implements ProjectCreationValidationListener {
  private final RepositoryPolicyAccess policy;
  private final AllProjectsName allProjects;

  @Inject
  public ProjectCreationGuard(RepositoryPolicyAccess policy, AllProjectsName allProjects) {
    this.policy = policy;
    this.allProjects = allProjects;
  }

  @Override
  public void validateNewProject(CreateProjectArgs args) throws ValidationException {
    Project.NameKey parent = args.newParent == null ? allProjects : args.newParent;
    if (policy.forCurrentRequest(parent) != Access.WRITE) {
      throw new ValidationException(
          "Trade compliance policy denies project creation under this parent");
    }
  }
}
