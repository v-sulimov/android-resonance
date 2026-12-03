# Changelog

All notable changes to **Resonance** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0-beta3] - 2026-12-04

### Added
- Custom themed media playback notification with album cover art, themed Resonance fallback artwork, live Favorite toggle button (automatically hidden in Offline Mode), and real-time theme and locale updates.
- Dedicated monochrome adaptive launcher icon layer for themed Android home screens.

### Changed
- Redesigned portrait Now Playing layout to smoothly scale artwork and keep Shuffle, Favorite, and Repeat controls pinned and accessible on compact screens and large font scales.
- Unified playlist details header cover art proportions and corner radius with album details.

### Fixed
- Unwanted reverse overscroll bounce after swiping tracks in the Now Playing artwork pager.
- Server Library Scan status verification and progress handling when starting a scan, returning from background, or encountering polling errors, along with status card contrast, description truncation, and landscape loading insets.
- Unnecessary repeated admin role checks on Settings preference changes and permanent suppression after transient network errors.
- Instant Mix queue resolution race when toggling Offline Mode mid-action.

## [1.0.0-beta2] - 2026-12-03

### Added
- Option to enable and disable scrobbling.
- Ability to trigger a server library scan.

### Fixed
- App icon rendering on certain screen resolutions.
- Animation lag when opening track options.

## [1.0.0-beta1] - 2026-11-30

Initial public beta release of **Resonance** — a free, open-source, privacy-first Android music client for self-hosted Subsonic-compatible music servers.
