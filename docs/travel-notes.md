# Issue #8: Android travel notebook

## Integration

Copy `app/src/main/java/com/example/travelguide/notes/` and add to the application manifest:

```xml
<activity android:name=".notes.TravelNotesActivity" android:exported="false" />
```

Normal guest navigation uses `new Intent(activity, TravelNotesActivity.class)`. There is no login, account-scoped data, Internet request, or photo/storage permission. A note uses a stable UUID, title, body, optional location, creation/update timestamps and up to six ordered photos.

To create a note from a saved map pin:

```java
Intent open = TravelNotesActivity.newForPin(this, String.valueOf(pin.id), pin.name);
startActivityForResult(open, NOTES_REQUEST);
```

Optionally supply current saved pins when opening Notes, e.g. `TravelNotesActivity.withSavedPins(open, mappedPins)`. Map each place to `new NotesStore.Pin(String.valueOf(id), label)`. Keep each ID stable and from the same PlaceStore namespace. The snapshot chooser holds every supplied pin; no cap silently drops older saved places (#263). Saved places whose name exceeds the 120-character pin label limit are truncated rather than dropped, and a single invalid saved place is skipped without hiding the rest of the list. The original pin still displays by saved label if it is later removed; no cross-database foreign key is assumed.

To let a user tap a linked place from the note list/editor, launch Notes for result without a new-task flag. On `RESULT_OK`, check `EXTRA_RESULT_ACTION` equals `ACTION_VIEW_PIN`, then read `EXTRA_PIN_ID` and `EXTRA_PIN_LABEL`. Resolve the pin's current location by ID in PlaceStore, then center/open it in the map. If it no longer exists, show a point-in-time message; do not guess coordinates from the saved label. Launching Notes without activity-result handling displays link labels without offering this action.

## Scope and storage

The native list browses all notes saved on this device. It does not access other users' private notes or implement a shared feed. If the rubric literally requires viewing other users' notes, that requirement remains separate. No cropped/unknown parts of the coursework image are asserted.

The system picker supplies temporary content URIs. The Activity imports bounded, resampled images to app-private files and does not persist source URIs; JPEG orientation is applied and metadata is not carried over into the app-private JPEG. SQLite journals photo associations together with note edits. User-triggered abandon/delete prunes unreferenced files; crash leftovers can be pruned after 24 hours. A rotation maintains the form and already copied photos; an import interrupted during rotation may need selecting the photos again.

## Verification

`python3 tests/test_notes_schema.py -v` uses the production DDL in host SQLite to test guest notes, optional pin pair validation, photo foreign keys/positions/uniqueness, rollback/cascade and ordering. Android CI creates a guest note and checks it after restarting the app. The system picker and real-map location handoff still need separate device checks.
