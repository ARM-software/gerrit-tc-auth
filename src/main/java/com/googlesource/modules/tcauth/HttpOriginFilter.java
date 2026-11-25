/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.common.net.InetAddresses;
import com.google.gerrit.server.permissions.ProjectPermission;
import java.io.IOException;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;

/** Captures the address resolved by Gerrit's HTTP container, including anonymous requests. */
public final class HttpOriginFilter implements Filter {
  @Override
  public void init(FilterConfig config) {}

  @Override
  public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String address = request.getRemoteAddr();
    ProjectPermission previousService = GitAudit.httpService();
    GitAudit.setHttpService(service(request));
    try (OriginContext.Scope ignored =
        address == null || !InetAddresses.isInetAddress(address)
            ? OriginContext.withUnknown()
            : OriginContext.withAddress(InetAddresses.forString(address))) {
      chain.doFilter(request, response);
    } finally {
      GitAudit.setHttpService(previousService);
    }
  }

  private static ProjectPermission service(ServletRequest request) {
    if (!(request instanceof HttpServletRequest)) return null;
    HttpServletRequest http = (HttpServletRequest) request;
    String path = http.getRequestURI();
    if (path == null) return null;
    String service;
    if ("GET".equals(http.getMethod()) && path.endsWith("/info/refs")) {
      service = http.getParameter("service");
    } else if ("POST".equals(http.getMethod())) {
      service = path.substring(path.lastIndexOf('/') + 1);
    } else {
      return null;
    }
    if ("git-upload-pack".equals(service)) return ProjectPermission.RUN_UPLOAD_PACK;
    if ("git-receive-pack".equals(service)) return ProjectPermission.RUN_RECEIVE_PACK;
    return null;
  }

  @Override
  public void destroy() {}
}
