# In-tree Maven repository

This folder is a Maven repository in standard layout. The root `pom.xml` declares it as the repository `local1`, so the build resolves these artifacts from the source tree.

## Cling and Seamless

Cling 2.0.1 and the Seamless libraries it needs are not on Maven Central. They were published only on the project's own repository at 4thline.org, which serves plain HTTP, so they are kept here and the build no longer contacts that host.

All files were fetched from `http://4thline.org/m2` on 2026-12-07 and are unmodified. They were published only on the Cling project's own repository at 4thline.org, which serves plain HTTP, so they are kept here and the build no longer contacts that host.

| Group | Artifact | Version | Files | Licence | SHA-256 of the jar |
| --- | --- | --- | --- | --- | --- |
| org.fourthline.cling | cling | 2.0.1 | pom (parent) | GNU Lesser General Public License, Version 2.1 or later | |
| org.fourthline.cling | cling-core | 2.0.1 | jar, pom | GNU Lesser General Public License, Version 2.1 or later | `b96dc30cf72b27820af908e6a2a9cab0a5e22b254e5024ddede812f9bf01a40f` |
| org.fourthline.cling | cling-support | 2.0.1 | jar, pom | GNU Lesser General Public License, Version 2.1 or later | `1257fe4e550c05f067fba0717e5d95a646a69b393fca0f4f0df7b192a6f9f46d` |
| org.seamless | parent | 1.1.0 | pom (parent) | GNU Lesser General Public License, Version 2 or later; Common Development and Distribution License, Version 1 or later | |
| org.seamless | parent | 1.1.2 | pom (parent) | GNU Lesser General Public License, Version 2 or later; Common Development and Distribution License, Version 1 or later | |
| org.seamless | seamless-http | 1.1.0 | jar, pom | as org.seamless:parent | `2e950517dccf60b4f39c5bca7233ca2fb83fbfef8480a55a8b02eff1b3f2731c` |
| org.seamless | seamless-swing | 1.1.0 | jar, pom | as org.seamless:parent | `cc3b34c1c969b37df129636858c0d19990806972aa256ec86c867f454515e937` |
| org.seamless | seamless-util | 1.1.2 | jar, pom | as org.seamless:parent | `ffef187401a3d6c90986386b5ee0953e8ea4e05d96576472b3a8e39fe895f473` |
| org.seamless | seamless-xml | 1.1.0 | jar, pom | as org.seamless:parent | `92cc735ebca2005af7daa43bb83b5c90217b6179e949c3801317760e52b258cf` |

The licence names are the ones declared in the artifacts' own poms. The poms give these project locations: `http://4thline.org/projects/cling/` for Cling and `http://seamless.org/` for Seamless.

The versions are pinned. Cling 2.1 removed a transport package that the application needs, see the comment at the dependency in `airsonic-main/pom.xml`.

Git ignores `*.jar`, so a jar added to this folder has to be added with `git add -f`.


