/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.extensions.api.access.PluginPermission;
import com.google.gerrit.extensions.config.CapabilityDefinition;
import com.google.gerrit.extensions.events.LifecycleListener;
import com.google.gerrit.extensions.registration.DynamicMap;
import com.google.gerrit.extensions.registration.PrivateInternals_DynamicMapImpl;
import com.google.gerrit.extensions.registration.RegistrationHandle;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.permissions.GlobalPermission;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.inject.Inject;
import com.google.inject.Singleton;

/** Registers and checks the capability used to modify classification assignments. */
@Singleton
public final class TradeComplianceCapability extends CapabilityDefinition
    implements LifecycleListener {
  public static final String PLUGIN_NAME = "tcauth";
  public static final String NAME = "tradeCompliance";
  private static final PluginPermission PERMISSION = new PluginPermission(PLUGIN_NAME, NAME, false);

  private final PermissionBackend permissions;
  private final DynamicMap<CapabilityDefinition> definitions;
  private RegistrationHandle registration;

  @Inject
  public TradeComplianceCapability(
      PermissionBackend permissions, DynamicMap<CapabilityDefinition> definitions) {
    this.permissions = permissions;
    this.definitions = definitions;
  }

  @Override
  public String getDescription() {
    return "Trade Compliance";
  }

  @Override
  public synchronized void start() {
    if (registration == null) {
      if (definitions.get(PLUGIN_NAME, NAME) != null) {
        throw new IllegalStateException("Trade Compliance capability already registered");
      }
      @SuppressWarnings("unchecked")
      PrivateInternals_DynamicMapImpl<CapabilityDefinition> writable =
          (PrivateInternals_DynamicMapImpl<CapabilityDefinition>) definitions;
      registration = writable.put(PLUGIN_NAME, NAME, () -> this);
    }
  }

  @Override
  public synchronized void stop() {
    if (registration != null) {
      registration.remove();
      registration = null;
    }
  }

  /** Check the current actor; regular project ACL and origin checks still apply separately. */
  public boolean canEdit(CurrentUser user) {
    if (user == null) return false;
    PermissionBackend.WithUser subject = permissions.user(user);
    if (subject.testOrFalse(GlobalPermission.ADMINISTRATE_SERVER)
        || subject.testOrFalse(PERMISSION)) return true;
    // The Arm reference port has this core capability; stock Gerrit does not.
    try {
      return subject.testOrFalse(GlobalPermission.valueOf("TRADE_COMPLIANCE"));
    } catch (IllegalArgumentException absentOnStockGerrit) {
      return false;
    }
  }
}
