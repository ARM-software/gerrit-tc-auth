/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.AccountGroup;
import com.google.gerrit.entities.GroupDescription;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.account.GroupBackend;
import com.google.gerrit.server.account.GroupMembership;
import com.google.gerrit.server.cache.PerThreadCache;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.Test;

public class GroupMembershipMemoTest {
  @Test
  public void scopesResultsToExactSubjectAndRequestThread() throws Exception {
    GroupBackend groups = mock(GroupBackend.class);
    AccountGroup.UUID id = AccountGroup.uuid("team");
    AccountGroup.UUID other = AccountGroup.uuid("other");
    when(groups.get(id)).thenReturn(mock(GroupDescription.Basic.class));
    when(groups.get(other)).thenReturn(mock(GroupDescription.Basic.class));
    CurrentUser first = mock(CurrentUser.class);
    CurrentUser second = mock(CurrentUser.class);
    GroupMembership firstGroups = mock(GroupMembership.class);
    GroupMembership secondGroups = mock(GroupMembership.class);
    when(first.getEffectiveGroups()).thenReturn(firstGroups);
    when(second.getEffectiveGroups()).thenReturn(secondGroups);
    when(firstGroups.contains(id)).thenReturn(true);
    when(firstGroups.contains(other)).thenReturn(false);
    when(secondGroups.contains(id)).thenReturn(false);
    GroupMembershipMemo memo = new GroupMembershipMemo(groups);
    try (PerThreadCache ignored = PerThreadCache.create()) {
      assertThat(memo.contains(first, "team")).isTrue();
      assertThat(memo.contains(first, "other")).isFalse();
      assertThat(memo.contains(first, "other")).isFalse();
      assertThat(memo.contains(first, "team")).isTrue();
      assertThat(memo.contains(second, "team")).isFalse();
      assertThat(memo.contains(second, "team")).isFalse();
      verify(groups, times(2)).get(id);
      verify(groups, times(1)).get(other);
      ExecutorService executor = Executors.newSingleThreadExecutor();
      try {
        assertThat(executor.submit(() -> memo.contains(first, "team")).get()).isTrue();
      } finally {
        executor.shutdownNow();
      }
      verify(groups, times(3)).get(id);
    }
    when(firstGroups.contains(id)).thenReturn(false);
    try (PerThreadCache ignored = PerThreadCache.create()) {
      assertThat(memo.contains(first, "team")).isFalse();
    }
    assertThat(memo.contains(first, "team")).isFalse();
    assertThat(memo.contains(first, "team")).isFalse();
    verify(groups, times(6)).get(id);
  }

  @Test
  public void unresolvedAndCancelledLookupsAreNeverCached() {
    GroupBackend groups = mock(GroupBackend.class);
    AccountGroup.UUID id = AccountGroup.uuid("team");
    CurrentUser subject = mock(CurrentUser.class);
    GroupMembership membership = mock(GroupMembership.class);
    when(subject.getEffectiveGroups()).thenReturn(membership);
    GroupMembershipMemo memo = new GroupMembershipMemo(groups);
    try (PerThreadCache ignored = PerThreadCache.create()) {
      assertThrows(IllegalStateException.class, () -> memo.contains(subject, "team"));
      when(groups.get(id)).thenReturn(mock(GroupDescription.Basic.class));
      when(membership.contains(id)).thenThrow(new CancellationException()).thenReturn(true);
      assertThrows(CancellationException.class, () -> memo.contains(subject, "team"));
      assertThat(memo.contains(subject, "team")).isTrue();
      assertThat(memo.contains(subject, "team")).isTrue();
      verify(groups, times(3)).get(id);
    }
  }
}
