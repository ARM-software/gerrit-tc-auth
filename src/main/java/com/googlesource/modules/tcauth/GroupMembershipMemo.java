/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.AccountGroup;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.account.GroupBackend;
import com.google.gerrit.server.cache.PerThreadCache;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Request-thread reuse of successfully resolved group membership, keyed by subject identity. */
@Singleton
final class GroupMembershipMemo {
  private static final class State {
    final Map<CurrentUser, Map<AccountGroup.UUID, Boolean>> subjects = new IdentityHashMap<>();
  }

  private final GroupBackend groups;
  private final PerThreadCache.Key<State> key = PerThreadCache.Key.create(State.class, this);

  @Inject
  GroupMembershipMemo(GroupBackend groups) {
    this.groups = groups;
  }

  boolean contains(CurrentUser subject, String id) {
    AccountGroup.UUID uuid = AccountGroup.uuid(id);
    PerThreadCache cache = PerThreadCache.get();
    if (cache == null) return lookup(subject, uuid);
    State state = cache.get(key, State::new);
    Map<AccountGroup.UUID, Boolean> memberships =
        state.subjects.computeIfAbsent(subject, unused -> new HashMap<>());
    Boolean value = memberships.get(uuid);
    if (value != null) return value;
    boolean result = lookup(subject, uuid);
    memberships.put(uuid, result);
    return result;
  }

  private boolean lookup(CurrentUser subject, AccountGroup.UUID uuid) {
    if (groups.get(uuid) == null) throw new IllegalStateException("unresolved policy group");
    return subject.getEffectiveGroups().contains(uuid);
  }
}
