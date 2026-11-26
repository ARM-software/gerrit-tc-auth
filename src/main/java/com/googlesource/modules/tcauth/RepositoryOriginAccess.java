/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.name.Named;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.eclipse.jgit.lib.Config;

/** Origin-only upper bound; a positive result does not grant Gerrit permissions. */
public final class RepositoryOriginAccess {
  private final ClassificationResolver resolver;
  private final Catalogue catalogue;
  private final Provider<CurrentUser> user;
  private final boolean batch;
  private final Provider<SubnetPolicy> subnet;
  private final List<CidrMatcher.Cidr> trustedLocal;

  @Inject
  RepositoryOriginAccess(
      ClassificationResolver resolver,
      Catalogue catalogue,
      Provider<CurrentUser> user,
      @Named("tcAuthBatch") boolean batch,
      Provider<SubnetPolicy> subnet,
      @GerritServerConfig Config config) {
    this.resolver = resolver;
    this.catalogue = catalogue;
    this.user = user;
    this.batch = batch;
    this.subnet = subnet;
    this.trustedLocal =
        CidrMatcher.parseList(config.getStringList("tradeCompliance", null, "trustedLocal"));
  }

  public Access forCurrentRequest(Project.NameKey project) {
    Optional<Set<String>> ids = resolver.resolve(project);
    if (ids.isEmpty()) return Access.NONE;
    if (!subnet.get().allows(project)) return Access.NONE;
    return evaluate(ids.get(), catalogue.snapshot());
  }

  Access evaluate(Set<String> ids, Catalogue.Snapshot snapshot) {
    if (ids.isEmpty()) return Access.WRITE;
    if (!snapshot.available() || ids.stream().anyMatch(id -> !snapshot.contains(id)))
      return Access.NONE;
    if (OriginContext.current().isInternal() || batch) return Access.WRITE;
    return evaluateKnown(ids, snapshot, address());
  }

  /** Evaluates classifications already verified against this snapshot using the captured peer. */
  Access evaluateKnown(
      Set<String> ids, Catalogue.Snapshot snapshot, Optional<InetAddress> address) {
    if (ids.isEmpty()) return Access.WRITE;
    OriginContext.Origin origin = OriginContext.current();
    if (origin.isInternal() || batch) return Access.WRITE;
    if (address.isPresent()
        && (address.get().isLoopbackAddress()
            || trustedLocal.stream().anyMatch(cidr -> cidr.matches(address.get()))))
      return Access.WRITE;
    return address.isPresent() ? snapshot.origin(ids, address.get()) : Access.NONE;
  }

  Optional<InetAddress> address() {
    var address = OriginContext.current().address();
    if (address.isEmpty() && !OriginContext.isScoped()) {
      try {
        CurrentUser requestUser = user.get();
        SocketAddress socket =
            requestUser.isIdentifiedUser() ? requestUser.asIdentifiedUser().getRemotePeer() : null;
        if (socket instanceof InetSocketAddress) {
          address = Optional.ofNullable(((InetSocketAddress) socket).getAddress());
        }
      } catch (CancellationException e) {
        throw e;
      } catch (RuntimeException e) {
        return Optional.empty();
      }
    }
    return address;
  }
}
