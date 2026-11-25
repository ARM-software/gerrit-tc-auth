/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import java.net.InetAddress;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Explicit origin scopes for request continuations and trusted server work. */
public final class OriginContext {
  private static final Origin UNKNOWN = new Origin(null, false);
  private static final ThreadLocal<Origin> CURRENT = new ThreadLocal<>();

  private OriginContext() {}

  public static Origin current() {
    Origin origin = CURRENT.get();
    return origin == null ? UNKNOWN : origin;
  }

  public static boolean isScoped() {
    return CURRENT.get() != null;
  }

  public static Scope withAddress(InetAddress address) {
    return install(new Origin(Objects.requireNonNull(address), false));
  }

  public static Scope withInternal() {
    return install(new Origin(null, true));
  }

  public static Scope withUnknown() {
    return install(new Origin(null, false));
  }

  static boolean firstDiagnostic(String key) {
    Origin origin = CURRENT.get();
    return origin == null || origin.diagnostics.add(key);
  }

  /** Restore a captured origin on a worker; never infer trust from a missing peer. */
  public static Scope withOrigin(Origin origin) {
    return install(Objects.requireNonNull(origin));
  }

  private static Scope install(Origin origin) {
    Origin previous = CURRENT.get();
    CURRENT.set(origin);
    return new Scope(previous);
  }

  public static final class Origin {
    private final InetAddress address;
    private final boolean internal;
    private final Set<String> diagnostics = ConcurrentHashMap.newKeySet();

    private Origin(InetAddress address, boolean internal) {
      this.address = address;
      this.internal = internal;
    }

    public Optional<InetAddress> address() {
      return Optional.ofNullable(address);
    }

    public boolean isInternal() {
      return internal;
    }
  }

  public static final class Scope implements AutoCloseable {
    private final Origin previous;
    private boolean closed;

    private Scope(Origin previous) {
      this.previous = previous;
    }

    @Override
    public void close() {
      if (!closed) {
        if (previous == null) {
          CURRENT.remove();
        } else {
          CURRENT.set(previous);
        }
        closed = true;
      }
    }
  }
}
