/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.permissions.DefaultPermissionBackend;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.gerrit.server.permissions.ProjectPermission;
import java.util.EnumSet;
import org.junit.Test;

public class TcPermissionBackendTest {
  @Test
  public void readOnlyPolicyRestrictsWritesAndAbsentUserUsesItsOwnGroups() throws Exception {
    DefaultPermissionBackend delegate = mock(DefaultPermissionBackend.class);
    PermissionBackend.WithUser baseUser = mock(PermissionBackend.WithUser.class);
    PermissionBackend.ForProject baseProject = mock(PermissionBackend.ForProject.class);
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    IdentifiedUser.GenericFactory users = mock(IdentifiedUser.GenericFactory.class);
    IdentifiedUser absent = mock(IdentifiedUser.class);
    Account.Id account = Account.id(23);
    Project.NameKey project = Project.nameKey("secret");
    when(users.create(account)).thenReturn(absent);
    when(delegate.absentUser(account)).thenReturn(baseUser);
    when(baseUser.project(project)).thenReturn(baseProject);
    when(policy.decision(project, absent))
        .thenReturn(
            new RepositoryPolicyAccess.Decision(Access.READ, "test", "X", "1", "192.0.2.1"));
    when(baseProject.test(EnumSet.of(ProjectPermission.READ, ProjectPermission.WRITE_CONFIG)))
        .thenReturn(EnumSet.of(ProjectPermission.READ, ProjectPermission.WRITE_CONFIG));
    TcPermissionBackend backend =
        new TcPermissionBackend(delegate, policy, () -> mock(CurrentUser.class), users);
    PermissionBackend.ForProject scoped = backend.absentUser(account).project(project);
    assertThat(scoped.test(EnumSet.of(ProjectPermission.READ, ProjectPermission.WRITE_CONFIG)))
        .containsExactly(ProjectPermission.READ);
    assertThrows(AuthException.class, () -> scoped.check(ProjectPermission.WRITE_CONFIG));
    scoped.check(ProjectPermission.READ);
  }
}
