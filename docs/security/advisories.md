# Security advisories and public CVEs

This page lists public CVEs and security advisories that concern Airsonic-Pulse or the projects it descends from (Subsonic, Airsonic, Airsonic-Advanced), with their status in Airsonic-Pulse.

An entry appears here only when it is resolved: it was checked and Airsonic-Pulse is not affected, or it is fixed in a released version. An identifier that is not on this page has not been assessed here. That says nothing about whether Airsonic-Pulse is affected.

Advisories for bundled libraries are not listed here. They are covered in the release notes of the version that updates the library.

To report a vulnerability, follow the [security policy](../../.github/SECURITY.md).

## Checked and not affected

| Identifier | Published for | Summary | Status | Versions checked | How it was checked |
| --- | --- | --- | --- | --- | --- |
| CVE-2025-10669 | Airsonic-Advanced up to 10.6.0 | A user with upload rights sets the upload target to a folder outside the music library, for example the deployment folder of the application server, which can lead to code execution. | Not affected by the published attack | 13.3.0, 13.4.0-rc.1 | Tested on Linux, with music folders that contain no symbolic links. For a user with the upload role, a target outside the configured music folders cannot be reached. Absolute paths outside them, relative paths, and a folder whose name only starts like that of a music folder are refused. In a path with `..` those parts are dropped, so the file stays inside the music folder. |
| CVE-2019-10907 | Airsonic 10.2.1 | The remember-me cookie was signed with a fixed key and MD5. | Not affected with default settings | 13.3.0, 13.4.0-rc.1 | Code review. The key is generated at each start unless an operator configures one, and the cookie is signed with SHA-256. |
| CVE-2019-10908 | Airsonic 10.2.1 | Recovery passwords came from a random source that is not suitable for secrets. | Not affected | 13.3.0, 13.4.0-rc.1 | Code review. Recovery passwords come from a cryptographic random source. |
