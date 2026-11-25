/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.googlesource.modules.tcauth.HttpOriginFilter;
import com.googlesource.modules.tcauth.OriginContext;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import org.junit.Test;

public class HttpOriginFilterTest {
  @Test
  public void capturesResolvedPeerAndRestoresPreviousScope() throws Exception {
    ServletRequest request = mock(ServletRequest.class);
    ServletResponse response = mock(ServletResponse.class);
    when(request.getRemoteAddr()).thenReturn("192.0.2.10");
    try (OriginContext.Scope internal = OriginContext.withInternal()) {
      new HttpOriginFilter()
          .doFilter(
              request,
              response,
              (req, res) -> {
                assertThat(OriginContext.current().address().get().getHostAddress())
                    .isEqualTo("192.0.2.10");
                assertThat(OriginContext.current().isInternal()).isFalse();
              });
      assertThat(OriginContext.current().isInternal()).isTrue();
    }
  }

  @Test
  public void invalidPeerDoesNotInheritAnInternalScope() throws Exception {
    ServletRequest request = mock(ServletRequest.class);
    ServletResponse response = mock(ServletResponse.class);
    when(request.getRemoteAddr()).thenReturn("not-an-address");
    try (OriginContext.Scope internal = OriginContext.withInternal()) {
      new HttpOriginFilter()
          .doFilter(
              request,
              response,
              (req, res) -> {
                assertThat(OriginContext.current().address()).isEmpty();
                assertThat(OriginContext.current().isInternal()).isFalse();
              });
    }
  }
}
