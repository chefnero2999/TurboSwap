# Workspace space and recovery

On inspection, the sandbox filesystem reported roughly 18 GiB free. A regenerable 66 MiB `.dartServer/.analysis-driver` cache was removed; no app source, signing key, models, uploads, APKs or existing backups were deleted. `build/` remains present (~79 MiB) but is excluded from Arena persisted snapshots. A rough local file walk estimated ~86.1 MiB of snapshot-eligible files before the new 1.89 MiB archive below; this is not a platform quota measurement or guarantee of persistence. Two older release APKs occupy ~63.5 MiB and were retained.


Later, the user explicitly authorized removal of old workspace APKs and showed separate phone copies. Deleted only `releases/TurboSwap-v0.17.2-build23-arm64-video-test.apk` and `releases/TurboSwap-v0.18.0-build25-arm64-test.apk` from the workspace, freeing 66,571,254 bytes (~63.5 MiB). Both attached screenshot files were deleted from workspace uploads after reading, per standing user request. All three recovery archives and the signing key were verified present. Estimated eligible file sizes thereafter ~24.5 MiB; platform quota and snapshot inclusion are not verified. Phone files and chat attachments are not under workspace control and were not deleted.




