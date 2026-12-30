# Message Inspector

An [Open Integration Engine (OIE)](https://github.com/OpenIntegrationEngine/engine) extension that adds structured HL7v2 message inspection to the OIE Web Client.

## Features

- **Tree View** — Parsed HL7v2 messages displayed as a collapsible segment/field/component tree
- **Search & Filter** — Incremental tree search with auto-expand to matching nodes
- **Field Descriptions** — Names and descriptions from the HL7 standard for all fields and components
- **Detailed Field Descriptions** — Full HL7 standard text loaded on demand (v2.5+; older versions show the text of the nearest version that describes the same field, marked with its version)
- **Optionality** — Full HL7 optionality codes (R, RE, O, C, CE, B, W, X) with color-coded display
- **Repetitions** — Proper handling of repeating fields (~), shown as numbered child nodes
- **Validation** — Required-field and structural validation with color-coded results
- **Table Lookups** — HL7 coded value tables with scroll-to-match for the current value
- **Tree-to-Text Navigation** — Click a tree node to highlight the corresponding text in the raw message
- **Message Browser Integration** — "Inspect Message" action in the OIE Message Browser (API 4.7+)
- **Anonymization** — Replace personal data in the open message with one click, driven by shared profiles (see below)
- **RBAC** — Tab is hidden for users without the `accessInspector` permission; changing anonymization profiles needs `manageAnonymizationProfiles`
- **All HL7v2 Versions** — Complete support from v2.1 through v2.9

## Anonymization

**Anonymize** replaces personal data in the message shown in the inspector, for example before you attach it to a ticket. The message stored in OIE is not changed. **Restore original** brings the original back until you edit the text.

- The message is changed in place, not re-encoded: delimiters, line endings, escape sequences, repetitions and empty components stay as they are.
- Replacements are consistent within a message: the same patient ID gets the same pseudonym in PID-3, MRG-1 and IN1-49, the same name the same placeholder name.
- Pseudonyms keep length and character classes (digits stay digits), so length and format checks still pass. They are random, not derived from the original value. Check digits are not recalculated.
- Code components stay: identifier type and assigning authority (CX.4/CX.5), name type, address type, country, phone use codes, titles such as "Dr.".
- Segments without a known definition and without field rules (custom Z-segments) are reported and left unchanged. Free text is only replaced where a rule says so: check the result before you share it.

### Profiles

A profile has **data type rules** (e.g. every XPN field is a name) and **field rules** for single fields, components or subcomponents (`PID-7`, `PID-3.1`, `OBX-5.5`), optionally with a condition on another field of the segment (`OBX-5` only if `OBX-2` is `TX`, `FT` or `ST`). A field rule replaces the data type rule for its field; the action *Keep* exempts a field. Data type rules also cover fields that only later HL7 versions define, such as PID-40 in a v2.5 message, fields that later versions withdrew but senders still fill (PID-2, PID-4, PID-9, ORC-12 ...), and v2.1/v2.2 messages, whose fields use older type names (AD, PN, CN_PHYSICIAN, CM_PAT_ID ...) or generic types such as ST for what later versions type as XPN or CX.

| Action | Effect |
|---|---|
| Placeholder name | Family, given and middle names become placeholder names; XCN/XON identifiers become pseudonyms |
| Placeholder address | Street, city and postal code are replaced; other designation, county and census tract are cleared |
| Placeholder phone / e-mail | Phone numbers become pseudonyms, e-mail addresses `anonymizedN@example.org` |
| Pseudonym | Random value of the same format; in coded fields (CE, CWE) the texts next to the identifiers are cleared |
| Year only | `19650312` becomes `19650101`; precision and time zone stay |
| Replace text | The whole field becomes `ANONYMIZED` |
| Clear | The value is removed |
| Keep | Exception from a data type rule |
| Auto | Chooses one of the above from the data type |

The built-in **Default** profile covers:

- **Data types**: every XPN, XCN, PPN, NDL and CNN (names of patients, relatives, insured persons, guarantors and staff), XAD (addresses), XTN (phone, e-mail), CX, DLN and PLN (patient, case, visit, license and other identifiers), in all segments
- **PID**: date of birth and death (year only), race, county, religion, ethnic group, birth place (cleared), SSN (pseudonym), PID-40 telecommunication
- **NK1, GT1, IN1, IN2, IN3**: dates of birth, social security and insurance numbers, employers, birth places, sensitive demographics, contact persons
- **STF, PRA** (staff master files): dates of birth and death (year only), staff IDs including the backup person and the record key in MFE-4 (pseudonym), e-mail address, job title, race, ethnic group, religion and signature (cleared)
- **NTE-3**, **OBR-13**, **ACC-8**: free text replaced; **OBX-5** replaced for text results (TX, FT, ST) and emptied for embedded documents (ED); accident location and "brought in by" cleared
- **Kept**: insurance company (IN1-3, IN1-5, IN1-7, IN2-25) and ordering facility (ORC-22, ORC-23)

Profiles are stored on the OIE server (configuration table) and shared by all users. The built-in profile is read-only; duplicate it to make your own. Everyone with `accessInspector` can use the profiles; creating, changing and deleting them needs the `manageAnonymizationProfiles` permission. In the profile editor, **Apply to message** tries a profile, including unsaved changes, on the open message.

The REST API offers the same: `POST /api/extensions/message-inspector/anonymize` with the text/plain body `{"message": "...", "profileId": "default"}`.

## Building

```
mvn clean package
```

The build produces a ZIP file in `message-inspector-plugin/target/` that can be installed as an OIE extension.

## Installation

Compatible with OIE **4.6.0** and **4.7.0**.

1. Extract the ZIP into the OIE `extensions/` directory
2. Restart the OIE server
3. The extension appears as "Message Inspector" in the Web Client navigation and as an "Inspect Message" action in the Message Browser

## Development Note

This extension was developed with AI assistance (Claude Code). All code was reviewed and tested by the maintainers.

## License

This extension is licensed under the **Mozilla Public License 2.0 (MPL-2.0)**.

### Third-Party Data Attribution

This extension includes reference data derived from third-party sources:

#### HL7 Terminology (THO)

The file `hl7-tables.json` contains coded value tables extracted from the
[HL7 Terminology (THO)](https://terminology.hl7.org/) v6.3.0.

- **License:** [CC0-1.0](https://creativecommons.org/publicdomain/zero/1.0/) (Creative Commons Public Domain)
- No attribution required, but credit is given here voluntarily.

Some tables, table names and codes in this file come from the HL7 Version 2.x Access
Database instead (see below, CC BY 4.0). The added tables are listed in the file under
`_meta.fromHl7Database`.

#### HL7 Version 2.x Access Database

The files `hl7-segment-definitions.json` and `hl7-field-descriptions.json` contain
segment/field/component definitions and detailed field description texts generated
from the [HL7 Version 2.x (All Versions) Access Database](https://www.hl7.org/implement/standards/product_brief.cfm?product_id=185)
by HL7 International. The segment definitions were compared with the published HL7 v2.x
standard documents and corrected where the database differs from them.

- **Content License:** [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) (Creative Commons Attribution 4.0 International)
- **Software License:** [Apache License, Version 2.0](https://www.apache.org/licenses/LICENSE-2.0)
- **Attribution:** The content of the HL7 Version 2.x (All Versions) Access Database is copyright HL7 International. Used under CC BY 4.0.

Both licenses are compatible with the MPL 2.0 license of this extension.

## Author

Getinge IT Solutions GmbH
