/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.project.CreateProjectArgs;
import com.google.gerrit.server.validators.ValidationException;
import com.googlesource.modules.tcauth.Access;
import com.googlesource.modules.tcauth.ProjectCreationGuard;
import com.googlesource.modules.tcauth.RepositoryPolicyAccess;
import org.junit.Test;

public class ProjectCreationGuardTest {
  @Test
  public void checksProspectiveParentAndDefaultsToAllProjects() throws Exception {
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    AllProjectsName root = new AllProjectsName("All-Projects");
    Project.NameKey parent = Project.nameKey("restricted-parent");
    ProjectCreationGuard guard = new ProjectCreationGuard(policy, root);
    CreateProjectArgs args = new CreateProjectArgs();
    when(policy.forCurrentRequest(root)).thenReturn(Access.WRITE);
    guard.validateNewProject(args);
    args.newParent = parent;
    when(policy.forCurrentRequest(parent)).thenReturn(Access.READ);
    assertThrows(ValidationException.class, () -> guard.validateNewProject(args));
    when(policy.forCurrentRequest(parent)).thenReturn(Access.NONE);
    assertThrows(ValidationException.class, () -> guard.validateNewProject(args));
    when(policy.forCurrentRequest(parent)).thenReturn(Access.WRITE);
    guard.validateNewProject(args);
    args.newParent = null;
    when(policy.forCurrentRequest(root)).thenReturn(Access.NONE);
    assertThrows(ValidationException.class, () -> guard.validateNewProject(args));
  }
}
