/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.CurrentUser;
import com.google.inject.Inject;
import com.google.inject.Provider;
import java.net.InetAddress;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** Combines origin and group eligibility, independently of normal Gerrit ACLs. */
public final class RepositoryPolicyAccess {
  private final ClassificationResolver resolver;
  private final Catalogue catalogue;
  private final RepositoryOriginAccess origin;
  private final Provider<CurrentUser> user;
  private final GroupMembershipMemo memberships;
  private final Provider<SubnetPolicy> subnet;

  @Inject
  RepositoryPolicyAccess(
      ClassificationResolver resolver,
      Catalogue catalogue,
      RepositoryOriginAccess origin,
      Provider<CurrentUser> user,
      GroupMembershipMemo memberships,
      Provider<SubnetPolicy> subnet) {
    this.resolver = resolver;
    this.catalogue = catalogue;
    this.origin = origin;
    this.user = user;
    this.memberships = memberships;
    this.subnet = subnet;
  }

  public Access forCurrentRequest(Project.NameKey project) {
    try {
      return forCurrentRequest(project, user.get());
    } catch (CancellationException e) {
      throw e;
    } catch (RuntimeException e) {
      return Access.NONE;
    }
  }

  public Access forCurrentRequest(Project.NameKey project, CurrentUser subject) {
    return decision(project, subject).access;
  }

  static final class Decision {
    final Access access;
    final String reason;
    private final Optional<Set<String>> ids;
    private final Catalogue.Snapshot snapshot;
    private final Optional<InetAddress> peer;

    Decision(
        Access access,
        String reason,
        Optional<Set<String>> ids,
        Catalogue.Snapshot snapshot,
        Optional<InetAddress> peer) {
      this.access = access;
      this.reason = reason;
      this.ids = ids;
      this.snapshot = snapshot;
      this.peer = peer;
    }

    String classifications() {
      return ids.map(v -> String.join(",", new java.util.TreeSet<>(v))).orElse("unavailable");
    }

    String generation() {
      return snapshot.available() ? Long.toString(snapshot.generation()) : "unavailable";
    }

    String address() {
      return peer.map(InetAddress::getHostAddress).orElse("unavailable");
    }
  }

  Decision decision(Project.NameKey project, CurrentUser subject) {
    Optional<Set<String>> ids = resolver.resolve(project);
    Catalogue.Snapshot snapshot = catalogue.snapshot();
    Optional<InetAddress> peer = origin.address();
    if (ids.isEmpty())
      return new Decision(Access.NONE, "classification_unavailable", ids, snapshot, peer);
    try {
      if (!subnet.get().allows(project, peer))
        return new Decision(Access.NONE, "subnet_denied", ids, snapshot, peer);
      if (!ids.get().isEmpty() && !snapshot.available())
        return new Decision(Access.NONE, "catalogue_unavailable", ids, snapshot, peer);
      if (ids.get().stream().anyMatch(id -> !snapshot.contains(id)))
        return new Decision(Access.NONE, "unknown_classification", ids, snapshot, peer);
      if (!snapshot.groups(ids.get(), id -> memberships.contains(subject, id))) {
        return new Decision(Access.NONE, "group_denied_or_unavailable", ids, snapshot, peer);
      }
      Access access = origin.evaluateKnown(ids.get(), snapshot, peer);
      return new Decision(
          access, ids.get().isEmpty() ? "unclassified" : "origin_limit", ids, snapshot, peer);
    } catch (CancellationException e) {
      throw e;
    } catch (RuntimeException e) {
      return new Decision(Access.NONE, "evaluation_unavailable", ids, snapshot, peer);
    }
  }
}
