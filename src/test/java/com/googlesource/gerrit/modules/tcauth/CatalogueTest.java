/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.googlesource.modules.tcauth.Access;
import com.googlesource.modules.tcauth.Catalogue;
import com.googlesource.modules.tcauth.Channel;
import com.googlesource.modules.tcauth.Disclosure;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Set;
import org.junit.Test;

public class CatalogueTest {
  private static final String POLICY =
      "[profile \"A\"]\n access = 192.0.2.1/24 READ\n access = 192.0.2.128/25 WRITE\n allowGroup = allowed\n denyGroup = denied\n groupDefault = no\n[profile \"B\"]\n access = 192.0.2.0/24 READ\n[notification \"A\"]\n email = FULL\n slack = METADATA_ONLY\n webhook = FULL https://EXAMPLE.org:443/events\n[notification \"B\"]\n webhook = DENY https://example.org/events\n";

  private static Catalogue catalogue(String text) throws Exception {
    Path path = Files.createTempFile("catalogue", ".config");
    Files.writeString(path, text);
    return new Catalogue(path, 0);
  }

  @Test
  public void evaluatesMixedAddressFamiliesAndLongestPrefixes() throws Exception {
    Catalogue.Snapshot snapshot =
        catalogue(
                "[profile \"A\"]\n"
                    + " access = 0.0.0.0/0 READ\n access = 192.0.2.128/25 WRITE\n"
                    + " access = ::/0 NONE\n access = 2001:db8::1/128 WRITE\n")
            .snapshot();
    assertEquals(Access.WRITE, snapshot.origin(Set.of("A"), InetAddress.getByName("192.0.2.130")));
    assertEquals(Access.READ, snapshot.origin(Set.of("A"), InetAddress.getByName("192.0.2.1")));
    assertEquals(Access.WRITE, snapshot.origin(Set.of("A"), InetAddress.getByName("2001:db8::1")));
    assertEquals(Access.NONE, snapshot.origin(Set.of("A"), InetAddress.getByName("2001:db8::2")));
  }

  @Test
  public void combinesNetworkGroupsAndChannels() throws Exception {
    Catalogue.Snapshot s = catalogue(POLICY).snapshot();
    Set<String> both = Set.of("A", "B");
    assertEquals(Access.READ, s.origin(both, InetAddress.getByName("192.0.2.130")));
    assertEquals(Access.NONE, s.origin(both, InetAddress.getByName("198.51.100.1")));
    assertTrue(s.groups(both, "allowed"::equals));
    assertFalse(s.groups(both, g -> true));
    assertFalse(
        s.groups(
            both,
            g -> {
              throw new IllegalStateException();
            }));
    try {
      s.groups(
          both,
          g -> {
            throw new java.util.concurrent.CancellationException();
          });
      fail("cancellation must propagate");
    } catch (java.util.concurrent.CancellationException expected) {
    }
    assertEquals(Disclosure.DENY, s.notification(both, Channel.EMAIL, null));
    assertEquals(Disclosure.METADATA_ONLY, s.notification(both, Channel.SLACK, null));
    assertEquals(
        Disclosure.DENY, s.notification(both, Channel.WEBHOOK, "https://example.org/events"));
    assertEquals(
        Disclosure.FULL,
        s.notification(Set.of("A"), Channel.WEBHOOK, "https://example.org/events"));
    assertEquals(
        Disclosure.METADATA_ONLY,
        s.notification(Set.of("A"), Channel.WEBHOOK, "https://example.org/other"));
    assertEquals(Access.NONE, s.origin(Set.of("unknown"), InetAddress.getLoopbackAddress()));
    assertEquals(Disclosure.FULL, s.notification(Set.of(), Channel.EMAIL, null));
  }

  @Test
  public void reloadRetainsLastGoodAndPublishesNewGeneration() throws Exception {
    Path path = Files.createTempFile("catalogue-reload", ".config");
    Files.writeString(path, POLICY);
    Catalogue c = new Catalogue(path, 0);
    Catalogue.Snapshot first = c.snapshot();
    long time = Files.getLastModifiedTime(path).toMillis();
    Files.writeString(
        path, "[profile \"A\"]\n access = 192.0.2.1/24 READ\n access = 192.0.2.2/24 WRITE\n");
    Files.setLastModifiedTime(path, FileTime.fromMillis(time + 2000));
    c.reload();
    assertSame(first, c.snapshot());
    Files.writeString(path, "[profile \"C\"]\n access = 2001:db8::/32 WRITE\n");
    Files.setLastModifiedTime(path, FileTime.fromMillis(time + 2000));
    c.reload();
    assertSame(first, c.snapshot());
    Files.writeString(path, "[profile \"C\"]\n access = 2001:db8::/32 WRITE\n");
    Files.setLastModifiedTime(path, FileTime.fromMillis(time + 4000));
    c.reload();
    assertEquals(first.generation() + 1, c.snapshot().generation());
    assertEquals(
        Access.WRITE, c.snapshot().origin(Set.of("C"), InetAddress.getByName("2001:db8::1")));
    assertTrue(first.contains("A"));
    assertEquals(Access.WRITE, first.origin(Set.of("A"), InetAddress.getByName("192.0.2.130")));
  }

  @Test
  public void lifecyclePollsAndStops() throws Exception {
    Path path = Files.createTempFile("catalogue-poll", ".config");
    Files.writeString(path, POLICY);
    Catalogue c = new Catalogue(path, 1);
    long time = Files.getLastModifiedTime(path).toMillis();
    c.start();
    try {
      Files.writeString(path, "[profile \"C\"]\n access = 0.0.0.0/0 READ\n");
      Files.setLastModifiedTime(path, FileTime.fromMillis(time + 2000));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
      while (!c.snapshot().contains("C") && System.nanoTime() < deadline) Thread.sleep(20);
      assertTrue(c.snapshot().contains("C"));
    } finally {
      c.stop();
    }
    Files.writeString(path, POLICY);
    Files.setLastModifiedTime(path, FileTime.fromMillis(time + 4000));
    Thread.sleep(1200);
    assertTrue(c.snapshot().contains("C"));
  }

  @Test
  public void missingInitialFileDeniesClassifiedAndRecovers() throws Exception {
    Path path = Files.createTempDirectory("catalogue-missing").resolve("policy");
    Catalogue c = new Catalogue(path, 0);
    assertFalse(c.snapshot().available());
    assertEquals(Access.NONE, c.snapshot().origin(Set.of("A"), InetAddress.getLoopbackAddress()));
    assertEquals(Access.WRITE, c.snapshot().origin(Set.of(), null));
    assertEquals(Disclosure.DENY, c.snapshot().notification(Set.of("A"), Channel.EMAIL, null));
    Files.writeString(path, POLICY);
    c.reload();
    assertTrue(c.snapshot().available());
    Files.delete(path);
    c.reload();
    assertTrue(c.snapshot().contains("A"));
  }

  @Test
  public void reportsFailureTransitionsAndNewInvalidReplacements() throws Exception {
    org.apache.log4j.Logger logger = org.apache.log4j.Logger.getLogger(Catalogue.class);
    java.util.List<org.apache.log4j.spi.LoggingEvent> records = new java.util.ArrayList<>();
    org.apache.log4j.AppenderSkeleton handler =
        new org.apache.log4j.AppenderSkeleton() {
          @Override
          protected void append(org.apache.log4j.spi.LoggingEvent event) {
            records.add(event);
          }

          @Override
          public boolean requiresLayout() {
            return false;
          }

          @Override
          public void close() {}
        };
    logger.addAppender(handler);
    try {
      Path path = Files.createTempDirectory("catalogue-log").resolve("policy");
      Catalogue c = new Catalogue(path, 0);
      c.reload();
      assertEquals(1, records.size());
      assertEquals(org.apache.log4j.Level.ERROR, records.get(0).getLevel());
      Files.writeString(path, POLICY);
      c.reload();
      long time = Files.getLastModifiedTime(path).toMillis();
      Files.writeString(path, "[invalid]\n value = x\n");
      Files.setLastModifiedTime(path, FileTime.fromMillis(time + 2000));
      c.reload();
      c.reload();
      assertEquals(2, records.size());
      Files.setLastModifiedTime(path, FileTime.fromMillis(time + 4000));
      c.reload();
      assertEquals(3, records.size());
    } finally {
      logger.removeAppender(handler);
    }
  }

  @Test
  public void rejectsInvalidRulesAndUnsafeEndpoints() throws Exception {
    for (String policy :
        new String[] {
          "[profile \"none\"]\n access = 0.0.0.0/0 READ\n",
          "[profile \"A\"]\n access = host.example/24 READ\n",
          "[profile \"A\"]\n access = 192.0.2.1/24 READ\n access = 192.0.2.2/24 WRITE\n",
          "[profile \"A\"]\n access = 0.0.0.0/0 READ\n allowGroup = a\n",
          "[profile \"A\"]\n access = 0.0.0.0/0 READ\n groupDefault = no\n",
          "[profile \"A\"]\n access = 0.0.0.0/0 READ\n disclosure = NORMAL\n",
          "[profile \"A\"]\n access = 0.0.0.0/0 READ\n[notification \"A\"]\n email = FULL\n email = DENY\n",
          "[profile \"A\"]\n access = 0.0.0.0/0 READ\n[notification \"A\"]\n webhook = FULL https://example.org\n webhook = DENY https://EXAMPLE.org:443/\n",
          "[notification \"missing\"]\n email = FULL\n"
        }) {
      assertFalse(catalogue(policy).snapshot().available());
    }
    for (String url :
        new String[] {
          "https://user@example.org/",
          "https://example.org/a/../b",
          "https://example.org/a%2fb",
          "https://example.org/#fragment"
        }) {
      try {
        Catalogue.endpoint(url);
        fail(url);
      } catch (IllegalArgumentException expected) {
      }
    }
  }
}
