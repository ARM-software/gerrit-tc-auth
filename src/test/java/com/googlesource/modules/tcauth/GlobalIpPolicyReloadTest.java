/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import com.google.gerrit.server.config.SitePaths;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

public class GlobalIpPolicyReloadTest {
  @Test
  public void missingInitialFilePermitsProjectOnlyAndInvalidReloadRetainsLastGood()
      throws Exception {
    Path site = Files.createTempDirectory("subnet-site");
    Files.createDirectories(site.resolve("etc"));
    GlobalIpPolicyProvider provider =
        new GlobalIpPolicyProvider(new IpSubnetAccessConfig(new SitePaths(site)));
    assertThat(provider.get().valid()).isTrue();
    Path file = site.resolve("etc/access-ipsubnet.config");
    Files.writeString(file, "[global]\n blockedSubnet = 192.0.2.0/24\n");
    provider.configUpdated(null);
    GlobalIpPolicyProvider.GlobalPolicy good = provider.get();
    assertThat(good.globalPolicy().blocked).hasSize(1);
    Files.writeString(file, "[global]\n allowSubnet = 192.0.2.0/24\n");
    provider.configUpdated(null);
    assertThat(provider.get()).isSameInstanceAs(good);
    Files.writeString(file, "[global]\n allowedSubnet = \n");
    provider.configUpdated(null);
    assertThat(provider.get()).isSameInstanceAs(good);
    Files.delete(file);
    provider.configUpdated(null);
    assertThat(provider.get()).isSameInstanceAs(good);
  }

  @Test
  public void emptyCidrIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> CidrMatcher.parseList(new String[] {""}));
  }
}
