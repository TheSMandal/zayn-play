# Zayn Play Provider Generator

Free, open-source Kotlin/JVM tool for creating CloudStream provider project scaffolds from a website URL.

## Bootstrap status
- Accepts a public website URL.
- Extracts ordinary homepage metadata: title, description, canonical URL, Open Graph image, language and JSON-LD presence.
- Generates a Kotlin provider scaffold and metadata report.
- Rejects non-HTTP(S), localhost and private-network destinations.

It does **not** extract protected media URLs, defeat DRM, or bypass logins, subscriptions, paywalls, CAPTCHA, or other access controls. Generated providers contain TODOs for documented/authorized interfaces only.

## Requirements
- JDK 17+
- Internet access to the target public website

## Run
```bash
gradle run --args="https://example.org"
```
Output: `build/generated-provider/`.

## Roadmap
1. Safe URL intake and public metadata analysis.
2. Parser templates for documented/authorized APIs.
3. CloudStream adapter pinned to a verified SDK.
4. Fixture tests and generated-provider compilation.
5. Zayn Play integration instructions.

No paid API key or account is required. Respect site terms, robots policy, copyright, privacy rules, and applicable law.

## License
GPL-3.0-only. https://www.gnu.org/licenses/gpl-3.0.html
