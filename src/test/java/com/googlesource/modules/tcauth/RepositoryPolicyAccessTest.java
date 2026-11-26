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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import com.google.gerrit.entities.AccountGroup;
import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.CachedProjectConfig;
import com.google.gerrit.entities.GroupDescription;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.account.GroupBackend;
import com.google.gerrit.server.account.GroupMembership;
import com.google.gerrit.server.cache.PerThreadCache;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import org.eclipse.jgit.lib.Config;
import org.junit.Test;

public class RepositoryPolicyAccessTest {
  @Test
  public void combinedDecisionReusesPeerAndValidatedClassifications() throws Exception {
    Project.NameKey project = Project.nameKey("example");
    ClassificationResolver resolver = mock(ClassificationResolver.class);
    Catalogue catalogue = mock(Catalogue.class);
    Catalogue.Snapshot snapshot = mock(Catalogue.Snapshot.class);
    RepositoryOriginAccess origin = mock(RepositoryOriginAccess.class);
    SubnetPolicy subnet = mock(SubnetPolicy.class);
    CurrentUser subject = mock(CurrentUser.class);
    GroupMembershipMemo memberships = mock(GroupMembershipMemo.class);
    Set<String> ids = Set.of("A");
    Optional<InetAddress> peer = Optional.of(InetAddress.getByName("192.0.2.1"));
    when(resolver.resolve(project)).thenReturn(Optional.of(ids));
    when(catalogue.snapshot()).thenReturn(snapshot);
    when(snapshot.available()).thenReturn(true);
    when(snapshot.contains("A")).thenReturn(true);
    when(snapshot.groups(eq(ids), any())).thenReturn(true);
    when(origin.address()).thenReturn(peer);
    when(subnet.allows(project, peer)).thenReturn(true);
    when(origin.evaluateKnown(ids, snapshot, peer)).thenReturn(Access.READ);
    RepositoryPolicyAccess access = new RepositoryPolicyAccess(
        resolver, catalogue, origin, () -> subject, memberships, () -> subnet);
    RepositoryPolicyAccess.Decision decision = access.decision(project, subject);
    assertThat(decision.access).isEqualTo(Access.READ);
    assertThat(decision.address()).isEqualTo("192.0.2.1");
    verify(origin, times(1)).address();
    verify(snapshot, times(1)).contains("A");
    verify(subnet).allows(project, peer);
    verify(origin).evaluateKnown(ids, snapshot, peer);
    when(snapshot.contains("A")).thenReturn(false);
    RepositoryPolicyAccess.Decision unknown = access.decision(project, subject);
    assertThat(unknown.access).isEqualTo(Access.NONE);
    assertThat(unknown.reason).isEqualTo("unknown_classification");
    verify(origin, times(1)).evaluateKnown(ids, snapshot, peer);
  }

  @Test
  public void requestMembershipReuseNeverCachesOrigin() throws Exception {
    Path path = Files.createTempFile("tc-policy-origin", ".config");
    Files.writeString(
        path,
        "[profile \"A\"]\n access = 192.0.2.0/24 READ\n allowGroup = permitted\n groupDefault = no\n");
    Catalogue catalogue = new Catalogue(path, 0);
    ProjectCache cache = mock(ProjectCache.class);
    AllProjectsName project = new AllProjectsName("All-Projects");
    ProjectState state = mock(ProjectState.class);
    CachedProjectConfig cachedConfig = mock(CachedProjectConfig.class);
    when(state.getConfig()).thenReturn(cachedConfig);
    PluginConfig config = mock(PluginConfig.class);
    when(cache.get(project)).thenReturn(Optional.of(state));
    when(state.getPluginConfig("trade-compliance")).thenReturn(config);
    when(config.getStringList("classification")).thenReturn(new String[] {"A"});
    when(config.getStringList("removeInheritedClassification")).thenReturn(new String[0]);
    ClassificationResolver resolver = new ClassificationResolver(cache, project);
    SubnetPolicy subnet = mock(SubnetPolicy.class);
    when(subnet.allows(eq(project), any())).thenReturn(true);
    CurrentUser subject = mock(CurrentUser.class);
    GroupMembership membership = mock(GroupMembership.class);
    when(subject.getEffectiveGroups()).thenReturn(membership);
    AccountGroup.UUID uuid = AccountGroup.uuid("permitted");
    when(membership.contains(uuid)).thenReturn(true);
    GroupBackend groups = mock(GroupBackend.class);
    when(groups.get(uuid)).thenReturn(mock(GroupDescription.Basic.class));
    RepositoryOriginAccess origin =
        new RepositoryOriginAccess(
            resolver, catalogue, () -> subject, false, () -> subnet, new Config());
    RepositoryPolicyAccess access =
        new RepositoryPolicyAccess(
            resolver, catalogue, origin, () -> subject, new GroupMembershipMemo(groups), () -> subnet);
    try (PerThreadCache ignored = PerThreadCache.create()) {
      try (OriginContext.Scope allowed =
          OriginContext.withAddress(InetAddress.getByName("192.0.2.1"))) {
        assertThat(access.forCurrentRequest(project, subject)).isEqualTo(Access.READ);
      }
      try (OriginContext.Scope denied =
          OriginContext.withAddress(InetAddress.getByName("198.51.100.1"))) {
        assertThat(access.forCurrentRequest(project, subject)).isEqualTo(Access.NONE);
      }
      verify(groups, times(1)).get(uuid);
    }
  }

  @Test
  public void groupAndOriginBothRestrictAndUnresolvedGroupsFailClosed() throws Exception {
    Path path = Files.createTempFile("tc-policy", ".config");
    Files.writeString(
        path,
        "[profile \"A\"]\n access = 192.0.2.0/24 READ\n allowGroup = permitted\n groupDefault = no\n");
    Catalogue catalogue = new Catalogue(path, 0);
    ProjectCache cache = mock(ProjectCache.class);
    AllProjectsName project = new AllProjectsName("All-Projects");
    ProjectState state = mock(ProjectState.class);
    CachedProjectConfig cachedConfig = mock(CachedProjectConfig.class);
    when(state.getConfig()).thenReturn(cachedConfig);
    PluginConfig config = mock(PluginConfig.class);
    when(cache.get(project)).thenReturn(Optional.of(state));
    when(state.getPluginConfig("trade-compliance")).thenReturn(config);
    when(config.getStringList("classification")).thenReturn(new String[] {"A"});
    when(config.getStringList("removeInheritedClassification")).thenReturn(new String[0]);
    ClassificationResolver resolver = new ClassificationResolver(cache, project);
    SubnetPolicy subnet = mock(SubnetPolicy.class);
    when(subnet.allows(eq(project), any())).thenReturn(true);
    CurrentUser subject = mock(CurrentUser.class);
    GroupMembership membership = mock(GroupMembership.class);
    when(subject.getEffectiveGroups()).thenReturn(membership);
    AccountGroup.UUID uuid = AccountGroup.uuid("permitted");
    when(membership.contains(uuid)).thenReturn(true);
    GroupBackend groups = mock(GroupBackend.class);
    when(groups.get(uuid)).thenReturn(mock(GroupDescription.Basic.class));
    RepositoryOriginAccess origin =
        new RepositoryOriginAccess(
            resolver, catalogue, () -> subject, false, () -> subnet, new Config());
    RepositoryPolicyAccess access =
        new RepositoryPolicyAccess(
            resolver, catalogue, origin, () -> subject, new GroupMembershipMemo(groups), () -> subnet);
    try (OriginContext.Scope ignored =
        OriginContext.withAddress(InetAddress.getByName("192.0.2.1"))) {
      assertThat(access.forCurrentRequest(project, subject)).isEqualTo(Access.READ);
      when(membership.contains(uuid)).thenReturn(false);
      assertThat(access.forCurrentRequest(project, subject)).isEqualTo(Access.NONE);
      when(membership.contains(uuid)).thenReturn(true);
      when(groups.get(uuid)).thenReturn(null);
      assertThat(access.forCurrentRequest(project, subject)).isEqualTo(Access.NONE);
    }
  }
}
