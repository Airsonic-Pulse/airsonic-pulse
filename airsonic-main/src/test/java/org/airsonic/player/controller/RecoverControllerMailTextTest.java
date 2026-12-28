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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The password recovery mail names the product by its current name. */
class RecoverControllerMailTextTest {

    @Test
    void recoveryMailNamesTheProduct() {
        assertEquals("Airsonic-Pulse Password", RecoverController.recoveryMailSubject());

        String text = RecoverController.recoveryMailText("someone", "s3cret");
        assertTrue(text.contains("reset your Airsonic-Pulse password"), text);
        assertTrue(text.contains("Your Airsonic-Pulse server"), text);
        assertTrue(text.contains("Username: someone"), text);
        assertTrue(text.contains("Password: s3cret"), text);
        assertFalse(text.replace("Airsonic-Pulse", "").contains("Airsonic"), text);
    }
}
