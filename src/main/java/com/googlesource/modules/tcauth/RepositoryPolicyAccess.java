/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.AccountGroup;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.account.GroupBackend;
import com.google.inject.Inject;
import com.google.inject.Provider;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** Combines origin and group eligibility, independently of normal Gerrit ACLs. */
public final class RepositoryPolicyAccess {
  private final ClassificationResolver resolver;
  private final Catalogue catalogue;
  private final RepositoryOriginAccess origin;
  private final Provider<CurrentUser> user;
  private final GroupBackend groups;
  private final Provider<SubnetPolicy> subnet;

  @Inject
  RepositoryPolicyAccess(
      ClassificationResolver resolver,
      Catalogue catalogue,
      RepositoryOriginAccess origin,
      Provider<CurrentUser> user,
      GroupBackend groups,
      Provider<SubnetPolicy> subnet) {
    this.resolver = resolver;
    this.catalogue = catalogue;
    this.origin = origin;
    this.user = user;
    this.groups = groups;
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
    final String classifications;
    final String generation;
    final String address;

    Decision(
        Access access, String reason, String classifications, String generation, String address) {
      this.access = access;
      this.reason = reason;
      this.classifications = classifications;
      this.generation = generation;
      this.address = address;
    }
  }

  Decision decision(Project.NameKey project, CurrentUser subject) {
    Optional<Set<String>> ids = resolver.resolve(project);
    Catalogue.Snapshot snapshot = catalogue.snapshot();
    String classifications =
        ids.map(v -> String.join(",", new java.util.TreeSet<>(v))).orElse("unavailable");
    String generation = snapshot.available() ? Long.toString(snapshot.generation()) : "unavailable";
    String address = origin.address().map(a -> a.getHostAddress()).orElse("unavailable");
    if (ids.isEmpty())
      return new Decision(
          Access.NONE, "classification_unavailable", classifications, generation, address);
    try {
      if (!subnet.get().allows(project))
        return new Decision(Access.NONE, "subnet_denied", classifications, generation, address);
      if (!ids.get().isEmpty() && !snapshot.available())
        return new Decision(
            Access.NONE, "catalogue_unavailable", classifications, generation, address);
      if (ids.get().stream().anyMatch(id -> !snapshot.contains(id)))
        return new Decision(
            Access.NONE, "unknown_classification", classifications, generation, address);
      if (!snapshot.groups(
          ids.get(),
          id -> {
            AccountGroup.UUID uuid = AccountGroup.uuid(id);
            if (groups.get(uuid) == null)
              throw new IllegalStateException("unresolved policy group");
            return subject.getEffectiveGroups().contains(uuid);
          })) {
        return new Decision(
            Access.NONE, "group_denied_or_unavailable", classifications, generation, address);
      }
      Access access = origin.evaluate(ids.get(), snapshot);
      return new Decision(
          access,
          ids.get().isEmpty() ? "unclassified" : "origin_limit",
          classifications,
          generation,
          address);
    } catch (CancellationException e) {
      throw e;
    } catch (RuntimeException e) {
      return new Decision(
          Access.NONE, "evaluation_unavailable", classifications, generation, address);
    }
  }
}
