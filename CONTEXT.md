# MONTEIS

MONTEIS manages monitoring experiments, their sensors and documents, and who may see or change them.

## Experiments

**Experiment**:
A monitoring campaign with a name, a period and a comment, the unit that access and ownership are granted on.

**Master data**:
The descriptive fields of an Experiment (name, abbreviation, period, comment, Experiment Owners), as opposed to its sensors and measurements.
_Avoid_: Stammdaten, metadata

**Experiment abbreviation**:
The short, unique name people use to recognise an Experiment (e.g. `HG-A`); optional, set by a Monteis-Admin or a PI of the Experiment.
_Avoid_: Experimentkürzel, keyword, CITAVI keyword, short name

**Experiment document**:
A file a PI uploaded to a specific Experiment; a Monteis-Admin or a PI of the Experiment can delete it, which removes it from MONTEIS for good.
_Avoid_: Document (alone)

## Sensors

**DAS key**:
The key a sensor parameter's readings arrive under from the DAS; unique per sensor parameter, so it can identify one in a link or filter. A sensor parameter has none only before its first reading.

**Latest reading**:
The most recent reading of a sensor parameter that the user may see: its time, value and status. A sensor parameter has none before its first reading.
_Avoid_: Newest measurement, last measurement, last value

**Sensor document**:
A file a Monteis-Admin or a PI of one of the Sensor's Experiments uploaded to a specific Sensor; everyone who can see the Sensor can see it, and the same people who can upload it can delete it for good.
_Avoid_: Document (alone), Attachment, Experiment document

**Fulcrum ID**:
The optional link from a Sensor to its record in Fulcrum; only a Sensor with a Fulcrum ID takes its Sensor Fulcrum metadata from Fulcrum.
_Avoid_: Fulcrum record id, external id

**Sensor Fulcrum metadata**:
The name and coordinates MONTEIS takes from a Sensor's Fulcrum record.
_Avoid_: Fulcrum metadata (also fits a Fulcrum Document), Fulcrum data, Stammdaten, metadata (alone)

**Fulcrum refresh**:
Taking the current Sensor Fulcrum metadata over into the selected Sensors, or every visible Sensor when none is selected, on request; PIs and admins may refresh every Sensor they can see. Never creates or removes a Sensor, unlike the Fulcrum Document sync.
_Avoid_: Sync, import, Aktualisieren (alone)

**Last Fulcrum refresh**:
When MONTEIS last took the Sensor Fulcrum metadata of a Sensor over, on a Fulcrum refresh (whether or not anything changed) or on saving a new or changed Fulcrum ID; a Sensor without a Fulcrum ID has none.
_Avoid_: Last sync, updated at

## Alarming

**Sensor range**:
The plausibility limits of a sensor parameter, given by the sensor's manufacturer and set by a Monteis-Admin; values outside it are marked in colour.
_Avoid_: Range (alone), Alarm limits

**Alarm limits**:
The limits of a sensor parameter whose violation raises an alarm.
_Avoid_: Sensor range, Special alarm limits

**Notification active**:
A sensor parameter whose alarms go to the Recipients of every Experiment it belongs to; a Monteis-Admin or a PI of the sensor's main Experiment switches it on or off.
_Avoid_: Under alarm, monitored, Alarm gesetzt

**Notifying parameter**:
A Notification active sensor parameter seen from one Experiment it belongs to: when its alarm limits are crossed, it notifies that Experiment's Recipients.
_Avoid_: Notification parameter, alarmed parameter, alarming parameter

**Closely monitored**:
A sensor parameter with its own special alarm limits, set only by a Monteis-Admin, whose special-limit alarms go to the Closely monitored recipients.
_Avoid_: Spezialalarm, special alarm (alone), Notification active

**Closely monitored recipient**:
A Monteis-Admin who gets the alarms of every Closely monitored sensor parameter; there is one list for all of them, it starts empty and may stay empty. Losing the Monteis-Admin role ends it.
_Avoid_: Admin recipient, Empfänger

**Recipient**:
A user with access to an Experiment who gets the alarms of its Notification active sensor parameters; until a PI or Monteis-Admin first saves the list, the Experiment's PIs are its Recipients.
_Avoid_: Empfänger, subscriber

**Recipient candidate**:
A user who can be picked as a Recipient of an Experiment: an enabled member of its read or read + write group. Access through a role alone (Monteis-Admin) doesn't make someone a candidate.
_Avoid_: member (alone), Empfänger-Kandidat

## Documents from Fulcrum

**Fulcrum Document**:
A document from the Mont Terri literature that is maintained in Fulcrum and marked for MONTEIS, made up of its metadata (number, title, authors, year, category, keywords) and exactly one file; it only exists in MONTEIS once that file was copied, and it belongs to no Experiment, it only names Experiments in its keywords; every signed-in user can see it.
_Avoid_: Fulcrum entry, literature reference, citation, Experiment document, Document (alone)

**Experiment literature**:
The Fulcrum Documents whose keywords name an Experiment's abbreviation as `Experiment <abbreviation>`, ignoring case; an Experiment without an abbreviation has none, and an Experiment's literature does not include that of its sub-Experiments (`FE` vs `FE-M`).
_Avoid_: Experiment documents, related literature

**Attachment**:
Fulcrum's term for a file it holds; when Fulcrum lists several for one Fulcrum Document, the first one is taken.
_Avoid_: Fulcrum file

**Fulcrum Document sync**:
Making the Fulcrum Documents in MONTEIS match those Fulcrum marks for MONTEIS, on a schedule or on request; unlike a Fulcrum refresh it adds and removes Fulcrum Documents.
_Avoid_: Refresh, Fulcrum refresh, import

## People and access

**Experiment user**:
A user with read access to a specific Experiment, who sees it, its Sensors and their documents; every PI of an Experiment is also its Experiment user.
_Avoid_: Experiment reader, viewer, Experiment-Benutzer

**PI**:
A user with write access to a specific Experiment, who may change its Master data and its documents but not its Sensors.
_Avoid_: Principal investigator (spelled out), editor, Experiment-Admin, Experiment Admin

**Monteis-Admin**:
A user who may see and change every Experiment and Sensor in MONTEIS, including their documents, and the only one who may create Experiments and change Sensors.
_Avoid_: Admin (alone), superuser

**Experiment Owner**:
A PI of an Experiment who is listed as the contact person for questions about it; being an Experiment Owner grants no permissions.
_Avoid_: Owner (alone, ambiguous with the former creator column), responsible, contact

**Owner candidate**:
A PI of an Experiment who can be picked as its Experiment Owner.

**Contact details**:
First name, last name and e-mail of a user, always read from Keycloak and never stored in MONTEIS.
_Avoid_: Profile, user data
