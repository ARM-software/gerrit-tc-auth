/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.server.config.GerritServerConfig;
import com.google.gerrit.server.config.SitePaths;
import com.google.gerrit.extensions.events.LifecycleListener;
import com.google.common.flogger.FluentLogger;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.eclipse.jgit.lib.Config;

/** Atomically published, validated site policy. */
@Singleton
public final class Catalogue implements LifecycleListener {
  private static final FluentLogger log = FluentLogger.forEnclosingClass();
  private final Path path;
  private final long intervalSeconds;
  private ScheduledExecutorService executor;
  private volatile Snapshot current = new Snapshot(0, false, Collections.emptyMap());
  private FileTime attempted;
  private boolean failing;

  @Inject
  public Catalogue(@GerritServerConfig Config config, SitePaths site) {
    this(resolve(site.site_path, config.getString("tradeCompliance", null, "cataloguePath")),
        Math.max(1, config.getTimeUnit("tradeCompliance", null, "reloadInterval", 60, TimeUnit.SECONDS)));
  }

  private static Path resolve(Path site, String value) {
    return site.resolve(value == null ? "etc/trade-compliance.config" : value);
  }

  /** Interval zero disables polling, useful for offline use and tests. */
  public Catalogue(Path path, long intervalSeconds) {
    this.path = path;
    this.intervalSeconds = intervalSeconds;
    reload();
  }

  @Override
  public synchronized void start() {
    if (intervalSeconds > 0 && executor == null) {
      executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "trade-compliance-catalogue");
        t.setDaemon(true);
        return t;
      });
      executor.scheduleWithFixedDelay(this::reload, intervalSeconds, intervalSeconds, TimeUnit.SECONDS);
    }
  }

  @Override
  public synchronized void stop() {
    if (executor != null) {
      executor.shutdownNow();
      executor = null;
    }
  }

  public Snapshot snapshot() { return current; }

  public synchronized void reload() {
    boolean newAttempt = false;
    try {
      FileTime modified = Files.getLastModifiedTime(path);
      if (attempted != null && modified.compareTo(attempted) <= 0) return;
      attempted = modified;
      newAttempt = true;
      Config config = new Config();
      config.fromText(Files.readString(path, StandardCharsets.UTF_8));
      current = parse(config, current.generation + 1);
      failing = false;
    } catch (Exception e) {
      if (newAttempt || !failing) {
        log.atSevere().withCause(e).log(
            "Cannot load trade compliance catalogue %s; retaining last valid snapshot", path);
      }
      failing = true;
    }
  }

  private static Snapshot parse(Config c, long generation) {
    Map<String, Profile> profiles = new HashMap<>();
    for (String section : c.getSections()) {
      if (!section.equalsIgnoreCase("profile") && !section.equalsIgnoreCase("notification")) {
        throw new IllegalArgumentException("Unknown section: " + section);
      }
      if (!c.getNames(section).isEmpty()) {
        throw new IllegalArgumentException("Section requires a profile ID: " + section);
      }
    }
    for (String id : c.getSubsections("profile")) {
      checkId(id);
      checkKeys(c, "profile", id, Set.of("access", "allowgroup", "denygroup", "groupdefault"));
      List<Prefix> prefixes = new ArrayList<>();
      Set<String> seen = new HashSet<>();
      for (String rule : c.getStringList("profile", id, "access")) {
        String[] parts = rule.split("\\s+");
        if (parts.length != 2) throw new IllegalArgumentException("Invalid access rule");
        Prefix p = new Prefix(parts[0], Access.valueOf(parts[1].toUpperCase(Locale.ROOT)));
        if (!seen.add(p.key())) throw new IllegalArgumentException("Duplicate prefix");
        prefixes.add(p);
      }
      if (prefixes.isEmpty()) throw new IllegalArgumentException("Profile requires access");
      Set<String> allow = ids(c.getStringList("profile", id, "allowGroup"));
      Set<String> deny = ids(c.getStringList("profile", id, "denyGroup"));
      String def = scalar(c, "profile", id, "groupDefault");
      if ((!allow.isEmpty() || !deny.isEmpty()) && def == null) {
        throw new IllegalArgumentException("Missing groupDefault");
      }
      if (def != null && !def.equalsIgnoreCase("yes") && !def.equalsIgnoreCase("no")) {
        throw new IllegalArgumentException("Invalid groupDefault");
      }
      if (allow.isEmpty() && deny.isEmpty() && "no".equalsIgnoreCase(def)) {
        throw new IllegalArgumentException("Contradictory groupDefault");
      }
      profiles.put(id, new Profile(prefixes, allow, deny, !"no".equalsIgnoreCase(def)));
    }
    for (String id : c.getSubsections("notification")) {
      checkId(id);
      Profile p = profiles.get(id);
      if (p == null) throw new IllegalArgumentException("Notification references unknown profile");
      checkKeys(c, "notification", id, Set.of("email", "slack", "webhook"));
      String email = scalar(c, "notification", id, "email");
      String slack = scalar(c, "notification", id, "slack");
      if (email != null) p.email = level(email);
      if (slack != null) p.slack = level(slack);
      for (String value : c.getStringList("notification", id, "webhook")) {
        String[] parts = value.split("\\s+", 2);
        if (parts.length != 2 || p.webhooks.put(endpoint(parts[1]), level(parts[0])) != null) {
          throw new IllegalArgumentException("Invalid or duplicate webhook");
        }
      }
    }
    return new Snapshot(generation, true, profiles);
  }

  private static void checkId(String id) {
    if (id.isEmpty() || id.equalsIgnoreCase("none")) throw new IllegalArgumentException("Invalid profile ID");
  }
  private static Set<String> ids(String[] values) {
    Set<String> result = new HashSet<>();
    for (String value : values) {
      if (value.isEmpty()) throw new IllegalArgumentException("Empty group ID");
      result.add(value);
    }
    return Collections.unmodifiableSet(result);
  }
  private static void checkKeys(Config c, String section, String id, Set<String> allowed) {
    for (String key : c.getNames(section, id)) {
      if (!allowed.contains(key.toLowerCase(Locale.ROOT))) {
        throw new IllegalArgumentException("Unknown key: " + key);
      }
    }
  }
  private static String scalar(Config c, String section, String id, String key) {
    String[] values = c.getStringList(section, id, key);
    if (values.length > 1) throw new IllegalArgumentException("Repeated scalar: " + key);
    return values.length == 0 ? null : values[0];
  }
  private static Disclosure level(String s) { return Disclosure.valueOf(s.toUpperCase(Locale.ROOT)); }

  public static String endpoint(String value) {
    URI u = URI.create(value);
    String scheme = u.getScheme();
    if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
        || u.getHost() == null || u.getRawUserInfo() != null || u.getRawFragment() != null
        || u.getPort() < -1 || u.getPort() > 65535) {
      throw new IllegalArgumentException("Invalid webhook URL");
    }
    String path = u.getRawPath();
    if (path == null || path.isEmpty()) path = "/";
    for (String segment : path.split("/", -1)) {
      String decoded = segment.replaceAll("(?i)%2e", ".");
      if (decoded.equals(".") || decoded.equals("..") || segment.matches("(?i).*%(2f|5c).*")) {
        throw new IllegalArgumentException("Ambiguous webhook path");
      }
    }
    scheme = scheme.toLowerCase(Locale.ROOT);
    String host = u.getHost().toLowerCase(Locale.ROOT);
    int port = u.getPort();
    if ((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443)) port = -1;
    return scheme + "://" + host + (port < 0 ? "" : ":" + port) + path
        + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
  }

  private static final class Profile {
    final List<Prefix> prefixes;
    final Set<String> allow, deny;
    final boolean defaultGroup;
    Disclosure email = Disclosure.DENY, slack = Disclosure.METADATA_ONLY;
    final Map<String, Disclosure> webhooks = new HashMap<>();
    Profile(List<Prefix> p, Set<String> a, Set<String> d, boolean g) {
      prefixes = List.copyOf(p);
      allow = a;
      deny = d;
      defaultGroup = g;
    }
  }

  public static final class Snapshot {
    private final long generation;
    private final boolean available;
    private final Map<String, Profile> profiles;
    private Snapshot(long g, boolean a, Map<String, Profile> p) {
      generation = g;
      available = a;
      profiles = Collections.unmodifiableMap(new HashMap<>(p));
    }
    public long generation() { return generation; }
    public boolean available() { return available; }
    public boolean contains(String id) { return profiles.containsKey(id); }
    public Access origin(Set<String> ids, InetAddress address) {
      if (ids.isEmpty()) return Access.WRITE;
      if (!available || address == null) return Access.NONE;
      Access result = Access.WRITE;
      for (String id : ids) {
        Profile p = profiles.get(id);
        if (p == null) return Access.NONE;
        Prefix best = null;
        for (Prefix prefix : p.prefixes) {
          if (prefix.matches(address) && (best == null || prefix.bits > best.bits)) best = prefix;
        }
        Access value = best == null ? Access.NONE : best.access;
        if (value.ordinal() < result.ordinal()) result = value;
      }
      return result;
    }
    public boolean groups(Set<String> ids, Predicate<String> member) {
      if (ids.isEmpty()) return true;
      if (!available) return false;
      try {
        for (String id : ids) {
          Profile p = profiles.get(id);
          if (p == null) return false;
          for (String group : p.deny) if (member.test(group)) return false;
          boolean allowed = p.allow.isEmpty() && p.deny.isEmpty();
          for (String group : p.allow) if (member.test(group)) allowed = true;
          if (!allowed && !p.defaultGroup) return false;
        }
        return true;
      } catch (CancellationException e) { throw e; }
      catch (RuntimeException e) { return false; }
    }
    public Disclosure notification(Set<String> ids, Channel channel, String url) {
      if (ids.isEmpty()) return Disclosure.FULL;
      if (!available) return Disclosure.DENY;
      String normalized;
      try {
        normalized = channel == Channel.WEBHOOK ? endpoint(url) : null;
      } catch (RuntimeException e) {
        return Disclosure.DENY;
      }
      Disclosure result = Disclosure.FULL;
      for (String id : ids) {
        Profile p = profiles.get(id);
        if (p == null) return Disclosure.DENY;
        Disclosure value = channel == Channel.EMAIL ? p.email : channel == Channel.SLACK
            ? p.slack : p.webhooks.getOrDefault(normalized, Disclosure.METADATA_ONLY);
        if (channel == Channel.EMAIL && value == Disclosure.METADATA_ONLY) value = Disclosure.DENY;
        if (value.ordinal() < result.ordinal()) result = value;
      }
      return result;
    }
  }

  private static final class Prefix {
    final byte[] network;
    final int bits;
    final Access access;
    Prefix(String cidr, Access access) {
      String[] parts = cidr.split("/", -1);
      if (parts.length != 2 || !parts[1].matches("[0-9]+")) throw new IllegalArgumentException("Invalid CIDR");
      try {
        String literal = parts[0];
        if (literal.contains(":")) {
          if (!literal.matches("[0-9a-fA-F:.]+")) throw new IllegalArgumentException("Invalid IPv6");
        } else {
          String[] octets = literal.split("\\.", -1);
          if (octets.length != 4) throw new IllegalArgumentException("Invalid IPv4");
          for (String o : octets) {
            if (!o.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(o) > 255) {
              throw new IllegalArgumentException("Invalid IPv4");
            }
          }
        }
        network = InetAddress.getByName(literal).getAddress();
        bits = Integer.parseInt(parts[1]);
        if (bits > network.length * 8) throw new IllegalArgumentException("Invalid prefix length");
        for (int i = 0; i < network.length; i++) {
          int remaining = bits - i * 8;
          network[i] &= (byte) (remaining >= 8 ? 255 : remaining <= 0 ? 0 : 255 << (8 - remaining));
        }
        this.access = access;
      } catch (IOException e) { throw new IllegalArgumentException("Invalid address", e); }
    }
    String key() { return Arrays.toString(network) + "/" + bits; }
    boolean matches(InetAddress address) {
      byte[] bytes = address.getAddress();
      if (bytes.length != network.length) return false;
      for (int i = 0; i < bytes.length; i++) {
        int remaining = bits - i * 8;
        int mask = remaining >= 8 ? 255 : remaining <= 0 ? 0 : 255 << (8 - remaining);
        if ((bytes[i] & mask) != (network[i] & mask)) return false;
      }
      return true;
    }
  }
}
