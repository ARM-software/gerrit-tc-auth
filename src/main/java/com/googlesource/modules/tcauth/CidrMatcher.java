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

import com.google.common.collect.ImmutableList;
import com.google.common.net.InetAddresses;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/** Utility for IPv4/IPv6 CIDR matching. */
final class CidrMatcher {
  static ImmutableList<Cidr> parseList(String[] cidrs) {
    List<Cidr> out = new ArrayList<>(cidrs.length);
    for (String cidr : cidrs) {
      if (cidr == null || cidr.trim().isEmpty()) {
        throw new IllegalArgumentException("Empty CIDR");
      }
      out.add(Cidr.parse(cidr.trim()));
    }
    return ImmutableList.copyOf(out);
  }

  static final class Cidr {
    private final byte[] network;
    private final int prefixLength;
    private final String notation;

    private Cidr(byte[] network, int prefixLength, String notation) {
      this.network = network;
      this.prefixLength = prefixLength;
      this.notation = notation;
    }

    static Cidr parse(String cidr) {
      int slash = cidr.indexOf('/');
      if (slash <= 0 || slash == cidr.length() - 1) {
        throw new IllegalArgumentException(String.format("Invalid CIDR '%s'", cidr));
      }

      String addressPart = cidr.substring(0, slash);
      String prefixPart = cidr.substring(slash + 1);

      InetAddress base;
      try {
        base = InetAddresses.forString(addressPart);
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(String.format("Invalid CIDR '%s'", cidr), e);
      }

      int prefixLength;
      try {
        prefixLength = Integer.parseInt(prefixPart);
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException(String.format("Invalid CIDR '%s'", cidr), e);
      }

      byte[] address = base.getAddress();
      int maxBits = address.length * 8;
      if (prefixLength < 0 || prefixLength > maxBits) {
        throw new IllegalArgumentException(
            String.format("Invalid CIDR '%s': prefix out of range", cidr));
      }

      return new Cidr(
          mask(address, prefixLength), prefixLength, toNormalizedCidr(address, prefixLength));
    }

    boolean matches(InetAddress address) {
      byte[] candidate = address.getAddress();
      if (candidate.length != network.length) {
        return false;
      }
      byte[] masked = mask(candidate, prefixLength);
      for (int i = 0; i < masked.length; i++) {
        if (masked[i] != network[i]) {
          return false;
        }
      }
      return true;
    }

    @Override
    public String toString() {
      return notation;
    }

    private static byte[] mask(byte[] input, int prefixLength) {
      byte[] out = input.clone();
      int fullBytes = prefixLength / 8;
      int remainingBits = prefixLength % 8;

      if (fullBytes < out.length && remainingBits != 0) {
        int mask = 0xFF << (8 - remainingBits);
        out[fullBytes] = (byte) (out[fullBytes] & mask);
      }

      int zeroFrom = remainingBits == 0 ? fullBytes : fullBytes + 1;
      for (int i = zeroFrom; i < out.length; i++) {
        out[i] = 0;
      }
      return out;
    }

    private static String toNormalizedCidr(byte[] address, int prefixLength) {
      try {
        return InetAddress.getByAddress(mask(address, prefixLength)).getHostAddress()
            + "/"
            + prefixLength;
      } catch (UnknownHostException e) {
        throw new IllegalArgumentException("Invalid CIDR address bytes", e);
      }
    }
  }

  private CidrMatcher() {}
}
