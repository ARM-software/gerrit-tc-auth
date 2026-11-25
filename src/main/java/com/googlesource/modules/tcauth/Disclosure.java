/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

/** Ordered from most to least restrictive. */
public enum Disclosure {
  DENY,
  METADATA_ONLY,
  FULL
}
