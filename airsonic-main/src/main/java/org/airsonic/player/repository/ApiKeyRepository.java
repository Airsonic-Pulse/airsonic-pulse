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
package org.airsonic.player.repository;

import org.airsonic.player.domain.ApiKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface ApiKeyRepository extends JpaRepository<ApiKey, Integer> {

    Optional<ApiKey> findByKeyHash(String keyHash);

    List<ApiKey> findByUsernameOrderByCreatedAsc(String username);

    /**
     * Number of the user's keys that work at {@code now} or can be made to work again: every
     * key without an expiry or expiring after {@code now}, enabled or disabled. A disabled key
     * counts because its owner can enable it again; an expired key does not, because nothing
     * changes an expiry once the key exists.
     */
    @Query("select count(k) from ApiKey k where k.username = :username"
            + " and (k.expiresAt is null or k.expiresAt > :now)")
    long countUnexpired(@Param("username") String username, @Param("now") Instant now);
}
