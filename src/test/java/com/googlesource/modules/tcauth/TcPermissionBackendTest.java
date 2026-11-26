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
import com.google.gerrit.server.permissions.RefPermission;
import com.google.gerrit.server.permissions.ChangePermission;
import com.google.gerrit.server.IdentifiedUser.ImpersonationPermissionMode;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class TcPermissionBackendTest {
  @Test
  public void currentUserUsesOneSubjectAndPropagatesCancellation() {
    DefaultPermissionBackend delegate = mock(DefaultPermissionBackend.class);
    CurrentUser user = mock(CurrentUser.class);
    PermissionBackend.WithUser scoped = mock(PermissionBackend.WithUser.class);
    when(user.getUserForPermission()).thenReturn(user);
    when(delegate.user(user)).thenReturn(scoped);
    AtomicInteger calls = new AtomicInteger();
    TcPermissionBackend backend = new TcPermissionBackend(delegate, mock(RepositoryPolicyAccess.class),
        () -> { calls.incrementAndGet(); return user; }, mock(IdentifiedUser.GenericFactory.class));
    backend.currentUser();
    assertThat(calls.get()).isEqualTo(1);
    TcPermissionBackend cancelled = new TcPermissionBackend(delegate, mock(RepositoryPolicyAccess.class),
        () -> { throw new CancellationException(); }, mock(IdentifiedUser.GenericFactory.class));
    assertThrows(CancellationException.class, cancelled::currentUser);
  }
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
            new RepositoryPolicyAccess.Decision(Access.READ, "test", Optional.of(Set.of("X")),
                mock(Catalogue.Snapshot.class), Optional.empty()));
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
  @Test
  public void readOnlyAppliesToRefsProposedChangesAndImpersonation() throws Exception {
    DefaultPermissionBackend delegate = mock(DefaultPermissionBackend.class);
    PermissionBackend.WithUser baseUser = mock(PermissionBackend.WithUser.class);
    PermissionBackend.ForProject baseProject = mock(PermissionBackend.ForProject.class);
    PermissionBackend.ForRef baseRef = mock(PermissionBackend.ForRef.class);
    PermissionBackend.ForChange baseChange = mock(PermissionBackend.ForChange.class);
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    CurrentUser actor = mock(CurrentUser.class);
    CurrentUser real = mock(CurrentUser.class);
    Project.NameKey project = Project.nameKey("secret");
    when(actor.getRealUser()).thenReturn(real);
    when(delegate.user(actor, ImpersonationPermissionMode.REAL_USER)).thenReturn(baseUser);
    when(baseUser.project(project)).thenReturn(baseProject);
    when(baseProject.ref("refs/heads/main")).thenReturn(baseRef);
    when(baseRef.changeToBeCreated(true)).thenReturn(baseChange);
    when(policy.forCurrentRequest(project, real)).thenReturn(Access.READ);
    when(baseRef.test(EnumSet.of(RefPermission.READ, RefPermission.UPDATE))).thenReturn(EnumSet.of(RefPermission.READ, RefPermission.UPDATE));
    when(baseChange.test(Collections.singleton(ChangePermission.SUBMIT))).thenReturn(Collections.singleton(ChangePermission.SUBMIT));
    TcPermissionBackend backend = new TcPermissionBackend(delegate, policy, () -> actor, mock(IdentifiedUser.GenericFactory.class));
    PermissionBackend.ForRef ref = backend.user(actor, ImpersonationPermissionMode.REAL_USER).project(project).ref("refs/heads/main");
    assertThat(ref.test(EnumSet.of(RefPermission.READ, RefPermission.UPDATE))).containsExactly(RefPermission.READ);
    assertThrows(AuthException.class, () -> ref.check(RefPermission.UPDATE));
    assertThat(ref.testCond(RefPermission.UPDATE).value()).isFalse();
    assertThat(ref.changeToBeCreated(true).test(ChangePermission.SUBMIT)).isFalse();
    assertThrows(AuthException.class, () -> ref.changeToBeCreated(true).check(ChangePermission.SUBMIT));
    when(policy.forCurrentRequest(project, real)).thenReturn(Access.NONE);
    assertThat(backend.user(actor, ImpersonationPermissionMode.REAL_USER).project(project)
        .filter(Collections.emptyList(), null, PermissionBackend.RefFilterOptions.defaults())).isEmpty();
  }
}
