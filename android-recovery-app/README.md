# HOTX offline Android recovery sandbox

Separate app package org.hotxgenesis.recoverylab. Creates a new disposable source key in its private no-backup storage, saves an SDK-encrypted backup in the same sandbox, restores into a new independent encrypted file keyring, and verifies a fixed offline signing challenge after reopening. No network permission, transaction broadcast, external file import/export, real-asset use, or access to other apps. The original source keyring is preserved.

This is a sandbox recovery simulation, not a device-loss backup: uninstalling or clearing app data deletes the source, backup and restored copy. Use different disposable wallet and backup passwords; never send passwords or backup files to anyone. The CI certificate is disposable; this is not a production upgrade. A persistent release signing identity, secure off-device backup UX, real-device interruption tests and independent review remain required.
