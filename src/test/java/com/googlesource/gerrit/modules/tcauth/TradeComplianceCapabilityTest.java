/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.extensions.api.access.PluginPermission;
import com.google.gerrit.extensions.config.CapabilityDefinition;
import com.google.gerrit.extensions.registration.DynamicMap;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.permissions.GlobalPermission;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.googlesource.modules.tcauth.TradeComplianceCapability;
import org.junit.Test;

public class TradeComplianceCapabilityTest {
  @Test
  public void registersNamespacedCapabilityAndUnregisters() {
    DynamicMap<CapabilityDefinition> definitions = DynamicMap.emptyMap();
    TradeComplianceCapability capability =
        new TradeComplianceCapability(mock(PermissionBackend.class), definitions);
    capability.start();
    assertSame(capability, definitions.get("tcauth", "tradeCompliance"));
    capability.stop();
    assertNull(definitions.get("tcauth", "tradeCompliance"));
  }

  @Test
  public void checksNamedGrantAndAdministrator() {
    PermissionBackend backend = mock(PermissionBackend.class);
    PermissionBackend.WithUser subject = mock(PermissionBackend.WithUser.class);
    CurrentUser user = mock(CurrentUser.class);
    when(backend.user(user)).thenReturn(subject);
    TradeComplianceCapability capability =
        new TradeComplianceCapability(backend, DynamicMap.emptyMap());
    assertFalse(capability.canEdit(null));
    assertFalse(capability.canEdit(user));
    when(subject.testOrFalse(new PluginPermission("tcauth", "tradeCompliance", false)))
        .thenReturn(true);
    assertTrue(capability.canEdit(user));
    when(subject.testOrFalse(new PluginPermission("tcauth", "tradeCompliance", false)))
        .thenReturn(false);
    when(subject.testOrFalse(GlobalPermission.ADMINISTRATE_SERVER)).thenReturn(true);
    assertTrue(capability.canEdit(user));
  }
}
