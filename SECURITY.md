# Security

## Reporting a problem

Found a security hole in the patches, in Hush Unpacker or in the release files? Please report it privately. Open the [Security tab](https://github.com/SysAdminDoc/HushFacebook/security) and pick **Report a vulnerability**. Only I can see it there, so it can be fixed before anyone else hears about it.

Ordinary bugs and ideas still go in [issues](https://github.com/SysAdminDoc/HushFacebook/issues).

Leave out passwords, access tokens and cookies, and anything from your Facebook account that isn't needed to show the problem.

## Supported versions

Fixes go into `main` and the next release. Hushfacebook supports the Facebook builds the README names. That's the newest stable Facebook, often with the one before it for a while, plus one Facebook Lite build. Update the patches and Facebook before you report.

## Checking a download

Every release ships `SHA256SUMS.txt` with a line for the `.mpp` and for each file next to it. [Verify a download](README.md#verify-a-download) in the README shows how to compare yours.

Releases after 0.27.0 are signed as well. Morphe Manager shows `Signed by 18e3 a677 ca5d 26a1` on the Hushfacebook source and won't take an update that key didn't sign. If a bundle you got somewhere else, like a mirror or a chat group, shows a different key or none, don't patch with it.
