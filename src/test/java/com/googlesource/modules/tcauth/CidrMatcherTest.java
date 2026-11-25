/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

// Copyright (C) 2026 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;

import java.net.InetAddress;
import org.junit.Test;

public class CidrMatcherTest {
  @Test
  public void matchesIpv4() throws Exception {
    CidrMatcher.Cidr cidr = CidrMatcher.Cidr.parse("10.10.0.0/16");

    assertThat(cidr.matches(InetAddress.getByName("10.10.3.5"))).isTrue();
    assertThat(cidr.matches(InetAddress.getByName("10.11.3.5"))).isFalse();
  }

  @Test
  public void matchesIpv6() throws Exception {
    CidrMatcher.Cidr cidr = CidrMatcher.Cidr.parse("2001:db8:100::/40");

    assertThat(cidr.matches(InetAddress.getByName("2001:db8:100:abcd::1"))).isTrue();
    assertThat(cidr.matches(InetAddress.getByName("2001:db8:200::1"))).isFalse();
  }

  @Test
  public void failsOnInvalidPrefixLength() {
    IllegalArgumentException thrown =
        expectIllegalArgument(() -> CidrMatcher.Cidr.parse("10.0.0.0/80"));
    assertThat(thrown).hasMessageThat().contains("prefix out of range");
  }

  @Test
  public void failsOnInvalidFormat() {
    expectIllegalArgument(() -> CidrMatcher.Cidr.parse("10.0.0.0"));
  }

  @Test
  public void rejectsAbbreviatedIpv4() {
    expectIllegalArgument(() -> CidrMatcher.Cidr.parse("10/8"));
    expectIllegalArgument(() -> CidrMatcher.Cidr.parse("10.1/16"));
  }

  @Test
  public void rejectsHostname() {
    expectIllegalArgument(() -> CidrMatcher.Cidr.parse("localhost/8"));
  }

  private static IllegalArgumentException expectIllegalArgument(Runnable runnable) {
    try {
      runnable.run();
      throw new AssertionError("Expected IllegalArgumentException");
    } catch (IllegalArgumentException e) {
      return e;
    }
  }
}
