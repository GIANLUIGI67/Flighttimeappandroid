# Crew Jobs and salary capitals: shared spec (iOS 2.4.11 / Android 1.12.25)

Founder request, 18 Dec 2026:
- In the salary calculator, route and place fields default to capital letters.
- In Crew Jobs → Experience, every field takes several entries with a «+».
- Hours are entered by aircraft type and position (CPT, FO), with totals per type and position and total time.
- Hours (and the other lists) can be imported from electronic logbooks (all types).
- Everything is saved in the user's record in the database.
- With «I am actively looking» on, a weekly agent searches job sites by aircraft type and position, and offers to apply on the user's behalf. Nothing is sent without the user's tap on each job.
- Android gets the whole Crew Jobs section in the same release (today it shows «coming soon»).

iOS and Android must behave the same. Where this file and the code disagree, this file wins.

## 1. Salary: capital letters

Every route field and every place/location field in the salary calculator:
- opens the keyboard in capitals (iOS `.textInputAutocapitalization(.characters)`, Android `inputType` with `textCapCharacters`);
- forces the stored text to upper case while typing, also for pasted text (iOS: uppercase in `onChange`; Android: `InputFilter.AllCaps()` added to existing filters).

Other salary fields are unchanged.

## 2. CV data model

Positions: `CPT`, `FO`, `SO`, `CC`, `OTHER` (always in this order). Labels: Captain, First officer, Second officer, Cabin crew, Other (English CV/letter labels: Captain, First Officer, Second Officer, Cabin Crew, Other). `CC` was added the same day for cabin crew («also cabin crew jobs»): cabin crew record their hours per aircraft type with position CC; the weekly search treats CC hours like the cabinAttendant category.

```
CrewCv
  fullName, email, phone, base, roleTitle, summary : String      (unchanged)
  licences, typeRatings, employers, training, languages : [String]   (lists, each item one line)
  hoursEntries : [HoursEntry]                                     HoursEntry = { type: String, position: String, hours: Double }
  hoursTotalOverride : Double?   total time typed by the user (all aircraft); null = use the sum of entries
  hoursNote : String             free text left over from the old single "Flight hours" field
```

Rules:
- `type` is stored trimmed and upper case. `hours` ≥ 0, one decimal shown.
- Two entries with the same type and position are shown and saved merged (hours added).
- Totals: per type+position (the merged entries), per position, per type, and **total time** = `hoursTotalOverride` if set, otherwise the sum of all entries.

Migration from the old local format (all strings): each old list field is split on new lines into trimmed non-empty items. The old `totalHours` string becomes `hoursTotalOverride` if it parses as a number (comma or dot decimal, no other text), otherwise it goes to `hoursNote`.

## 2b. CV photo (founder, 18 Dec 2026: «upload of crew picture to include in the generated cv is missing»)

- In the CV form, at the top of Identity: a round thumbnail with «Add photo» / «Change photo» / «Remove photo». Source: photo library or camera (iOS PhotosPicker + camera; Android system photo picker + camera intent).
- The picked image is centre-cropped to a square and scaled to 600 × 600 px, saved as JPEG quality 0.85 locally (excluded from backup) as `CrewJobs/cv_photo.jpg`.
- Signed in: uploaded to Storage `crew_job_docs/{uid}/cv_photo` (content type `image/jpeg`; existing owner-only rules), and `cv.photoStoragePath` = that path in Firestore (empty string when removed; removing also deletes the Storage file). On a new device with no local photo but a `photoStoragePath`, download it once.
- PDF: the photo at the top right of the first page, 90 × 90 pt (A4 595 × 842 pt), with the name and role to its left. Preview screen shows it too. No photo: same layout as before.

## 3. Experience form

- Summary stays one multi-line text.
- Licences, Type ratings, Employment history, Training, Languages: each is a list. Each row is one text field with a delete control; a «+» button under the list adds an empty row and focuses it. Empty rows are dropped on save.
- Flight hours: a list of rows (aircraft type text field in capitals, position picker CPT/FO/SO/Cabin crew/Other, hours number field) with delete and «+». Under it, read-only totals: per position, per type, and total time. A field «Total time (all aircraft), optional» sets `hoursTotalOverride`.
- A button «Import from logbook» opens the import flow (section 5).

## 4. Firestore: `crew_jobs/{uid}`

Written with merge. Old app versions read the string fields, so they are kept, filled from the lists:

```
cv.fullName, cv.email, cv.phone, cv.base, cv.roleTitle, cv.summary   String
cv.licences, cv.typeRatings, cv.employers, cv.training, cv.languages  String = list joined with "\n"
cv.hours        String = "Total: {total} h" then one line per entry "{type} {position}: {hours} h"
                (hours with one decimal and a dot, no thousands separator), plus hoursNote on its own line if not empty
cv.licencesList, cv.typeRatingsList, cv.employersList, cv.trainingList, cv.languagesList   [String]
cv.hoursEntries        [{type, position, hours}]
cv.hoursTotalOverride  Number or null
cv.hoursTotal          Number (total time as defined above)
cv.hoursNote           String
cv.photoStoragePath    String (empty = no photo)
activelyLooking        Bool
categories             [String]  captain | firstOfficer | cabinAttendant | engineer | aviationManager
cvEditedAt             Number, epoch ms: when the user last changed the CV (null when unknown)
cvUpdatedAt, updatedAt server timestamps (upload time; not used to decide which CV wins)
```

Documents archive (unchanged on iOS, same on Android): file in Storage `crew_job_docs/{uid}/{docId}`, metadata in `crew_jobs/{uid}/documents/{docId}` with `kind, title, storagePath, contentType, sensitivity, createdAt, updatedAt, expiresAt`. Kinds: cv, licence, rating, logbook, medical, criminalRecord, other. Medical needs an expiry date.

## 5. Logbook import

Executable rules: `logbook_import_reference.py`. Test files and expected results: `fixtures/`. Both apps must reproduce every `*.expected.json` exactly in unit tests (same entries, order, rounding, totals, flights, unit and delimiter).

Summary of the rules (read the script for the exact behaviour):
1. Read UTF-8 (strip BOM) or UTF-16 with BOM.
2. Delimiter: tab, semicolon or comma, whichever appears most outside quotes in the first 20 non-empty lines (tie: tab, then semicolon, then comma). CSV quotes with `""` escapes.
3. Header names are normalised to lower-case letters and digits only. The header row is the first row that has a total-time column and either a type or a registration column. Synonym lists, in priority order, are in the script (`TYPE`, `REG`, `TOTAL`, `PIC`, `SIC`, `PICUS`).
4. No type column but a registration column (ForeFlight): find another row that has both registration and type columns (the Aircraft table) and map registration → type from the rows below it, up to the first blank row.
5. Times: `H:MM` cells as hours and minutes; otherwise numbers (decimal comma accepted). Unit: minutes if the total header contains "min", or if every non-`:` total cell is a whole number and the middle value (sorted, index n/2) is above 24; otherwise decimal hours. The user can switch decimal/minutes in the preview.
6. Each flight row: PIC → CPT, SIC + PICUS → FO, the rest of the total → OTHER. If the file has no PIC/SIC/PICUS columns, the whole total goes to the position the user picks in the preview (default OTHER). Rows whose first non-empty cell starts with "total" are skipped.
7. Sums are rounded once at the end: `floor(x*10 + 0.5) / 10`. Entries sorted by type, then position order.

Preview screen before anything is saved: detected format (delimiter, unit), number of flights, total, the entries table, the unit switch, the position picker (only when there are no PIC/SIC columns), a choice «Replace my hours» (default) or «Add to my hours», and a switch «Add aircraft types to Type ratings» (default off). Confirm applies it to the form; the normal save then syncs.

Supported files: .csv, .txt, .tsv. Name the formats in the help text: mccPILOTLOG, LogTen, ForeFlight, and any CSV with a type column and a total-time column.

## 6. Job matches (weekly agent)

Sources (functions/crew_jobs.js): LinkedIn public job search (pilots, cabin crew, engineers, managers), Pilot Career Centre (pilots), AirlineJobs.com (cabin crew, pilots, engineers), Workable widgets of cabin crew recruiters (Crewlink). Written only by Cloud Functions into `crew_jobs/{uid}/postings/{postingId}`:

```
title, company, location, url, applyUrl, applyEmail (String or null), source, descriptionSnippet  String
positions      [String]  CPT | FO | SO | CABIN | ENGINEER | MANAGER
aircraftTypes  [String]  upper-case type codes found in the ad
matchReasons   [String]  short English phrases, e.g. "A320 FO in your hours"
postedAt       Timestamp or null
foundAt        Timestamp
status         "new" | "applied" | "dismissed"
statusUpdatedAt Timestamp
```

The owner may update only `status` and `statusUpdatedAt` (Firestore rules enforce it). The function also writes `lastSearchAt` and `lastSearchFound` on `crew_jobs/{uid}`.

App screen «Job matches» (under the looking toggle, only when looking is on): list of postings, newest first, `dismissed` hidden. Row: title, company, location, aircraft types, a «New» badge for `new`. Detail: all fields, «Open ad», «Apply», «Not interested» (sets dismissed).

«Apply» (the user confirms every application; nothing is sent automatically):
- With `applyEmail`: open the system mail composer to that address, subject `Application: {title} – {fullName}`, body = cover letter (below), the CV PDF attached. iOS: if the composer reports «sent», set status `applied`. Android: after returning, ask «Did you send the application?» → Yes sets `applied`.
- Otherwise: copy the cover letter to the clipboard, tell the user it was copied, open `applyUrl` (or `url`) in the browser, and on return ask «Did you apply?» → Yes sets `applied`.

Cover letter (English, built on the device from the CV; skip any sentence whose data is empty):

```
Dear Hiring Team,

I would like to apply for the {title} position at {company}.

I am {a|an} {roleTitle} with {total} hours total time{, including {hours} hours on {type} as {positionLabel}}.
I hold {licences joined with "; "}. Type ratings: {typeRatings joined with ", "}.

My CV is attached. I am available for interview at your convenience.

Kind regards,
{fullName}
{email} · {phone}
```

«an» when roleTitle starts with a vowel letter (A, E, I, O, U), else «a»; with no total time: «I am {a|an} {roleTitle}.»; with total but no role: «I have {total} hours total time…». The «including …» part names the user's entries whose type is in the posting's `aircraftTypes` (largest first, at most two).

## 7. Strings

All new labels in every app language (iOS: en, it, es, fr, de, de-DE, ar, cs, ja, zh-Hans; Android: values, en, it, es, fr, de, ar, cs, ja, zh). The CV and the cover letter stay in English.

## Access (founder, 18 Dec 2026)

The weekly job search («I am actively looking») is **free on iPhone and Android for now**.
Both apps keep one switch, `CrewJobsAccess.lookingNeedsPro` (iOS) and
`CrewJobsAccess.LOOKING_NEEDS_PRO` (Android), both `false`. The server does not check Pro:
it searches for every profile with `activelyLooking == true`.

## Fixes after the independent review (18 Dec 2026)

- **Numbers typed by people** (hours fields, old `totalHours` migration, old cloud `hours`): groups of
  exactly three digits are thousands — `12,500` and `12.500` are 12500, `1,234.5` and `1.234,5` are
  1234.5. Otherwise a comma or dot is the decimal mark (`1,5`, `12,50`, `1500.5`). Anything else is
  not a number. Logbook cells keep the import rule of §7.
- **Cloud first:** neither app uploads the profile until it has read the cloud one on this device
  (new install, new phone or update). Offline: nothing is uploaded until it can read (server read,
  not cache). That read decides each item on its own:
  - CV, **the newest wins** (founder decision 19 Dec 2026). The time compared is `cvEditedAt`,
    the moment the user changed the CV (epoch ms), kept locally and written with the CV; never the
    upload time. Local empty -> take the cloud. Both present -> the one edited later wins; when the
    cloud wins it replaces the local one and nothing is uploaded. Edit time missing on either side
    (data from older versions) or equal -> the cloud wins. The local CV is uploaded only when it is
    newer than the cloud one, or the cloud has no CV.
  - «Actively looking» is taken when it is still off here; categories when none are chosen here.
- **The CV is uploaded only when it was changed on this device** (saved since the last confirmed
  upload, or found newer by that read). Toggling «looking» or a category writes only those fields
  and `updatedAt`, never `cv`, `cvEditedAt` or `cvUpdatedAt`, so an old local CV cannot overwrite a
  newer one (DeepSeek review, 19 Dec 2026).
- **Numbers typed by people** also accept a leading decimal mark (".5" = 0.5) on both apps; hours are
  always written with a dot, whatever the phone's language.
- **Hours on save (both apps):** rows with a blank type or hours ≤ 0 are dropped, types upper case,
  same type + position merged, sorted by type then CPT, FO, SO, CC, OTHER. Override ≤ 0 = none.
  «Replace my hours» on import also clears the override.
- **Server:** only `new` postings older than 90 days are deleted (dismissed and applied stay, so a
  dismissed ad never returns as new); a profile with type ratings but no category or positioned
  hours searches pilot jobs (CPT, FO); a profile with nothing gets `lastSearchNote: "no_positions"`;
  at most 12 LinkedIn requests per run; one user's error does not stop the others; timeout 30 min.

## Aircraft families (founder, 18 Dec 2026)

"Hours and aircraft types of the same family count as one total, also for job offers."

1. **Family of a type.** `functions/crew_jobs.js` `normalizeType` is the source of truth (B738, B739,
   B38M, "737" → B737; A319, A321, A20N → A320; A332, A339 → A330; B77W → B777; E190, E75L → E-JET;
   AT72 → ATR; DH8D, Q400 → DASH8; CRJ9 → CRJ; B350 → KINGAIR...). A type that matches no family stays
   as typed (trimmed, upper-case): C172 → C172. Blank → blank. The shared list
   `docs/crew-jobs/type-families.json` holds the expected answers; iOS `CrewCvLogic.family` and
   Android `CrewHours.family` must give exactly the same, and their tests read that file.
2. **Rows stay as typed.** The hours rows are still merged by exact type + position (B738 FO and
   B38M FO stay two rows). Only the totals group by family.
3. **Family label.** The family code alone when the only type typed in the group is the family code
   itself; otherwise the family code followed by the distinct types typed, sorted, in brackets:
   `B737 (B38M, B738)`, `A320 (A320, A321)`. A type with no family: its own name (`C172`).
4. **Totals by type → totals by family** (form and CV). One line per family, sorted by family code:
   label and total hours; when the family has hours in more than one position, the split by position
   in CPT, FO, SO, CC, OTHER order follows: `B737 (B38M, B738) 4500.0 (CPT 1500.0 · FO 3000.0)`.
   In the CV (preview and PDF), after the rows: `Total B737 (B38M, B738): 4500.0 h` for each family
   that groups more than one row, before the position totals.
5. **Cover letter.** The «including …» part groups the CV rows by family + position (hours added),
   keeps the groups whose family is one of the posting's aircraft types (posting types also go through
   the family rule), largest first, at most two: `4500.0 hours on B737 (B38M, B738) as First Officer`.
   The label is built from the types in that family + position group, with rule 3.
6. **Server.** Matching already uses families (hours of B738 and B38M add up under B737; a B737 ad
   matches them). Unchanged.
