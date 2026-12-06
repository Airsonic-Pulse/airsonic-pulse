# Docker

Airsonic-Pulse is available as a multi-architecture Docker image from the GitHub Container Registry.

## Image

```
ghcr.io/airsonic-pulse/airsonic-pulse
```

Supported architectures: `linux/amd64`, `linux/arm64`

## Quick Start

```bash
docker run -d \
  --name airsonic-pulse \
  -p 4040:4040 \
  -v ./data/airsonic:/var/airsonic \
  -v ./data/music:/var/music \
  -v ./data/playlists:/var/playlists \
  -v ./data/podcasts:/var/podcasts \
  -e PUID=1000 \
  -e PGID=1000 \
  -e TZ=Etc/UTC \
  ghcr.io/airsonic-pulse/airsonic-pulse:latest
```

Then open `http://localhost:4040` in your browser.

## Environment Variables

| Variable | Default | Description |
|---|---|---|
| `PUID` | `0` | User ID for the application process |
| `PGID` | `0` | Group ID for the application process |
| `CHOWN_MEDIA` | `false` | Set to `true` to let the container take ownership of the music, playlists and podcasts folders at every start. See [User Permissions](#user-permissions) |
| `TZ` | `Etc/UTC` | Container timezone |
| `AIRSONIC_PORT` | `4040` | HTTP listen port inside the container |
| `CONTEXT_PATH` | `/` | Servlet context path |
| `UPNP_PORT` | `4041` | DLNA/UPnP port |
| `JAVA_OPTS` | _(empty)_ | Additional JVM options (appended to defaults) |

The default heap is `-Xmx1024m -Xms512m`. Override via `JAVA_OPTS` if needed:

```bash
-e JAVA_OPTS="-Xmx2048m -Xms1024m"
```

## Volumes

| Container Path | Description |
|---|---|
| `/var/airsonic` | Application data, config, database, logs |
| `/var/music` | Default music library |
| `/var/playlists` | Default playlists folder |
| `/var/podcasts` | Default podcasts folder |

These are the same paths used by the standalone WAR deployment, making it straightforward to switch between Docker and non-Docker installations.

## User Permissions

### Which user the application runs as

By default the container starts as root (UID 0, GID 0) and the application runs as root. Set `PUID` and `PGID` to run it as another user: the entrypoint creates that user and group if they do not exist, and switches to them before it starts the application.

You can set the user in two ways:

- **`PUID` / `PGID` environment variables** (recommended): the entrypoint creates the user and prepares the application's own data folder.
- **`--user uid:gid` flag**: the container never runs as root, so the entrypoint cannot create a user or change the ownership of anything. All four folders must already be accessible to that UID and GID.

### What the container does with your folders

| Folder                                          | What happens at every start                                                                                          |
| ----------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| `/var/airsonic`                                 | Owner and group are set to `PUID:PGID`, for the folder and everything in it. This folder belongs to the application. |
| `/var/music`, `/var/playlists`, `/var/podcasts` | Left as they are. The owner, group and permissions of your files are not changed.                                    |

There is one exception. A folder that is **empty and owned by root** is handed to `PUID:PGID`. That is what a folder looks like when Docker has just created it for a new volume, so a first start works without any preparation.

At every start the container checks whether the application user can read and write each of the three folders, and writes a line to the container log when it cannot, for example:

```
Folder /var/music is not writable by UID 1300 (GID 1300): saving cover art, editing tags and uploads will fail.
```

The check looks at the folder itself, not at every file inside it.

### What the application needs

| Folder           | Read access                            | Write access                                                |
| ---------------- | -------------------------------------- | ----------------------------------------------------------- |
| `/var/music`     | Scanning the library and playing music | Only for saving cover art, editing tags and uploading files |
| `/var/playlists` | Importing playlists                    | Exporting playlists                                         |
| `/var/podcasts`  | Playing downloaded episodes            | Downloading episodes                                        |

If you only want to listen to an existing library, read access to the music folder is enough.

### Three ways to give the application access

**1. Run the application as the owner of your files.** Set `PUID` and `PGID` to the user and group that own the library. This is the simplest setup when one account owns everything.

**2. Share the files through a group.** Keep your own owner, give a group access, and add that group to the container with `group_add` (Compose) or `--group-add` (`docker run`). The application keeps those groups when it switches to `PUID`/`PGID`. This fits a library that several services use:

```yaml
services:
  airsonic:
    environment:
      - PUID=1300
      - PGID=1300
    group_add:
      - "1600"   # GID of the shared media group on the host
```

The files need matching group permissions on the host: read for listening, write for the features in the table above.

**3. Let the container take ownership.** Set `CHOWN_MEDIA=true`. At every start the container then sets the owner and group of the music, playlists and podcasts folders, and of every file in them, to `PUID:PGID`. Be aware of what this does:

- It changes your files on the host, not only inside the container.
- Other users and services that had access through the previous owner or group can lose it.
- On a large library it slows down every start.

Use it only when this container is the only thing that works with those folders. It is ignored when the application runs as root or when the container is started with `--user`.

### Upgrading from 13.3.0 or earlier

Up to 13.3.0 the container set the owner and group of all four folders to `PUID:PGID` at every start, including every file in the music library. From 13.4.0 it only does that for `/var/airsonic`.

- **If the container already ran with your current `PUID` and `PGID`,** your files already belong to that user and nothing changes.
- **Files added later by another user or program keep their owner.** Earlier versions changed them at the next restart. If saving cover art or uploading into such a folder now fails with "access denied", correct the ownership once on the host, or use one of the three setups above.
- **Ownership that earlier versions changed is not changed back.** If you ran the container as root, files in your library may be owned by root on the host.
- **To keep the old behaviour,** set `CHOWN_MEDIA=true`.

## Docker Compose

Compose files are provided in [`install/compose/`](../../install/compose/) for three database configurations:

**HSQLDB (embedded, default):**

```bash
cd install/compose
docker compose -f docker-compose.hsqldb.yaml up -d
```

**PostgreSQL:**

```bash
cd install/compose
docker compose -f docker-compose.postgres.yaml up -d
```

**MariaDB:**

```bash
cd install/compose
docker compose -f docker-compose.mariadb.yaml up -d
```

## External Database

To connect to an external database, set the Spring datasource properties via environment variables. Use lowercase with underscores — Spring Boot's relaxed binding maps them to the corresponding properties:

**PostgreSQL:**

```bash
-e spring_datasource_url="jdbc:postgresql://dbhost:5432/airsonic?stringtype=unspecified"
-e spring_datasource_username="airsonic"
-e spring_datasource_password="secret"
```

**MariaDB:**

```bash
-e spring_datasource_url="jdbc:mariadb://dbhost:3306/airsonic"
-e spring_datasource_username="airsonic"
-e spring_datasource_password="secret"
```

The JDBC driver is auto-detected from the URL — there is no need to set `spring.datasource.driver-class-name`.

## Ports

| Port | Protocol | Description |
|---|---|---|
| 4040 | TCP | HTTP web interface and API |
| 4041 | TCP | DLNA/UPnP (optional) |
| 1900 | UDP | DLNA/UPnP discovery (optional) |

## Health Check

The image includes a built-in health check that polls the `/rest/ping` endpoint every 15 seconds.

## Building the Image Locally

```bash
# Build the WAR first
mvn clean package -pl airsonic-main -am -DskipTests -q

# Prepare build context
mkdir -p install/docker/target/dependency
cp airsonic-main/target/airsonic.war install/docker/target/dependency/airsonic-main.war

# Build
cd install/docker
docker build -t airsonic-pulse:local .
```

## Transcoding

The Docker image includes `ffmpeg` and `lame` pre-installed. Symlinks are created automatically in `/var/airsonic/transcode/` at container startup.


