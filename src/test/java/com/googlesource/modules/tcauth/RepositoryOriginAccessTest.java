/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.server.IdentifiedUser;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.eclipse.jgit.lib.Config;
import org.junit.Test;

public class RepositoryOriginAccessTest {
  @Test
  public void trustIsBoundToResolvedOriginAndNeverRepairsUnknownPolicy() throws Exception {
    Path path = Files.createTempFile("tc-origin", ".config");
    Files.writeString(path, "[profile \"A\"]\n access = 192.0.2.0/24 READ\n");
    Catalogue catalogue = new Catalogue(path, 0);
    Config config = new Config();
    config.setString("tradeCompliance", null, "trustedLocal", "10.0.0.0/8");
    RepositoryOriginAccess access =
        new RepositoryOriginAccess(
            null,
            catalogue,
            () -> {
              throw new IllegalStateException();
            },
            false,
            () -> null,
            config);
    try (OriginContext.Scope ignored =
        OriginContext.withAddress(InetAddress.getByName("10.1.2.3"))) {
      assertThat(access.evaluate(Set.of("A"), catalogue.snapshot())).isEqualTo(Access.WRITE);
      assertThat(access.evaluate(Set.of("unknown"), catalogue.snapshot())).isEqualTo(Access.NONE);
    }
    try (OriginContext.Scope ignored =
        OriginContext.withAddress(InetAddress.getLoopbackAddress())) {
      assertThat(access.evaluate(Set.of("A"), catalogue.snapshot())).isEqualTo(Access.WRITE);
    }
    try (OriginContext.Scope ignored =
        OriginContext.withAddress(InetAddress.getByName("192.0.2.1"))) {
      assertThat(access.evaluate(Set.of("A"), catalogue.snapshot())).isEqualTo(Access.READ);
    }
    try (OriginContext.Scope ignored = OriginContext.withUnknown()) {
      assertThat(access.evaluate(Set.of("A"), catalogue.snapshot())).isEqualTo(Access.NONE);
    }
    try (OriginContext.Scope ignored = OriginContext.withInternal()) {
      assertThat(access.evaluate(Set.of("A"), catalogue.snapshot())).isEqualTo(Access.WRITE);
      assertThat(access.evaluate(Set.of("unknown"), catalogue.snapshot())).isEqualTo(Access.NONE);
    }
  }
  @Test
  public void identifiedSshPeerResolvesReadOnlyOrigin() throws Exception {
    Path path = Files.createTempFile("tc-ssh-origin", ".config");
    Files.writeString(path, "[profile \"A\"]\n access = 192.0.2.0/24 READ\n");
    Catalogue catalogue = new Catalogue(path, 0);
    IdentifiedUser user = mock(IdentifiedUser.class);
    when(user.isIdentifiedUser()).thenReturn(true);
    when(user.asIdentifiedUser()).thenReturn(user);
    when(user.getRemotePeer()).thenReturn(new InetSocketAddress(InetAddress.getByName("192.0.2.7"), 22));
    RepositoryOriginAccess access = new RepositoryOriginAccess(null, catalogue, () -> user, false, () -> null, new Config());
    assertThat(access.evaluate(Set.of("A"), catalogue.snapshot())).isEqualTo(Access.READ);
  }
}
