/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;

import com.googlesource.modules.tcauth.OriginContext;
import java.net.InetAddress;
import org.junit.Test;

public class OriginContextTest {
  @Test
  public void scopesRestoreOriginAndNeverInferInternalTrust() throws Exception {
    InetAddress address = InetAddress.getByName("192.0.2.1");
    assertThat(OriginContext.current().address()).isEmpty();
    assertThat(OriginContext.current().isInternal()).isFalse();
    try (OriginContext.Scope outer = OriginContext.withAddress(address)) {
      OriginContext.Origin captured = OriginContext.current();
      try (OriginContext.Scope inner = OriginContext.withInternal()) {
        assertThat(OriginContext.current().isInternal()).isTrue();
        try (OriginContext.Scope restored = OriginContext.withOrigin(captured)) {
          assertThat(OriginContext.current().address()).hasValue(address);
          assertThat(OriginContext.current().isInternal()).isFalse();
        }
        assertThat(OriginContext.current().isInternal()).isTrue();
      }
      assertThat(OriginContext.current().address()).hasValue(address);
      try (OriginContext.Scope unknown = OriginContext.withUnknown()) {
        assertThat(OriginContext.current().address()).isEmpty();
        assertThat(OriginContext.current().isInternal()).isFalse();
      }
    }
    assertThat(OriginContext.current().address()).isEmpty();
    assertThat(OriginContext.current().isInternal()).isFalse();
  }
}
