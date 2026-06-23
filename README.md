# ReferralsPlus

**Join the SQWARE Discord: [discord.sqware.gg](https://discord.sqware.gg).**

ReferralsPlus is a Paper referral plugin for Minecraft servers. It generates player referral codes, lets new players accept a code, stores referral history in SQLite, and can link Minecraft accounts to SQWARE website accounts.

Use it when you want referral tracking, optional referral rewards, and website account linking without depending on manual staff lookups.

## Features

- Player referral code generation.
- One-time referral acceptance with configurable new-player window.
- Same-address referral blocking.
- Optional referee and referrer reward commands.
- SQLite storage in `plugins/ReferralsPlus/referrals.db`.
- Admin lookup and referral list commands.
- PlaytimePlus integration for active-time referral baselines.
- SQWARE internal API integration for website account linking.
- Localhost-only safety check for the internal API by default.

## Requirements

- Paper `26.2+`
- Java `25+`
- Optional: PlaytimePlus
- Optional: PlaceholderAPI
- Maven

## Commands

```text
/refer
/refer <code>
/refer help
/refer info <player|uuid|code>
/refer list <player|uuid|code>
/refer reload

/website <code>
```

Aliases: `/referral`, `/referrals`

## Permissions

```text
referralsplus.use     - view and accept referrals, default true
referralsplus.website - link a website account with /website, default true
referralsplus.admin   - referral lookup and reload commands, default op
```

## Configuration

```yaml
codes:
  length: 8
  case-sensitive: false

acceptance:
  new-player-window-minutes: 1440
  block-same-address: true

database:
  file-name: "referrals.db"
```

Keep `internal-api.internal-api-key` private. If it is blank, ReferralsPlus also checks the `SQWARE_INTERNAL_API_KEY` environment variable.

## Build

```powershell
mvn package
```

The shaded jar is written to `target/ReferralsPlus-0.1.0.jar`.

## License

No license file is currently included in this plugin folder.
