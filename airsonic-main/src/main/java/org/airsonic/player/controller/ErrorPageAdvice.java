/*
 This file is part of Airsonic.

 Airsonic is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 Airsonic is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with Airsonic.  If not, see <http://www.gnu.org/licenses/>.

 Copyright 2026 (C) Airsonic Authors
 */
package org.airsonic.player.controller;

import org.airsonic.player.domain.User;
import org.airsonic.player.service.SecurityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Tells the error page whether the person looking at it is a logged-in administrator. The
 * page is rendered by the framework's error controller, which has no model of ours, and it
 * shows details about the server (Java, operating system, memory) that are meant for the
 * administrator only.
 * <p>
 * The answer is false whenever the user cannot be determined: no login, a request that was
 * authenticated without a session, or a failure while looking the user up.
 */
@ControllerAdvice(assignableTypes = BasicErrorController.class)
public class ErrorPageAdvice {

    private static final Logger LOG = LoggerFactory.getLogger(ErrorPageAdvice.class);

    @Autowired
    private SecurityService securityService;

    @ModelAttribute("adminRole")
    public boolean adminRole(HttpServletRequest request) {
        try {
            User user = this.securityService.getCurrentUser(request);
            return user != null && user.isAdminRole();
        } catch (RuntimeException e) {
            LOG.debug("Could not determine the user for the error page", e);
            return false;
        }
    }
}
