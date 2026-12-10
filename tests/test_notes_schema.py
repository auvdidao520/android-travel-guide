"""Host smoke for the exact SQLite schema from NotesStore, not an Android runtime test."""
from pathlib import Path
import json
import re
import sqlite3
import unittest

SOURCE = Path(__file__).resolve().parents[1] / (
    'app/src/main/java/com/example/travelguide/notes/NotesStore.java')
JAVA = SOURCE.read_text(encoding='utf-8')
SCHEMA = [
    ''.join(json.loads(part) for part in re.findall(r'"(?:[^"\\]|\\.)*"', statement))
    for statement in re.findall(r'db\.execSQL\((.*?)\);', JAVA, re.S)
]


class NotesSchema(unittest.TestCase):
    def setUp(self):
        self.assertEqual(5, len(SCHEMA))
        self.db = sqlite3.connect(':memory:')
        self.db.execute('PRAGMA foreign_keys=ON')
        for command in SCHEMA:
            self.db.execute(command)
        self.add_note('note-a')
        self.add_note('note-b', pin=('p01', 'West Lake'), updated=2)
        self.db.commit()

    def tearDown(self):
        self.db.close()

    def add_note(self, ident, *, pin=(None, None), updated=1):
        self.db.execute('INSERT INTO notes(id, title, body, pin_id, pin_label, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)',
                        (ident, "title", "body", *pin, 1, updated))

    def add_photo(self, ident, note, pos):
        self.db.execute('INSERT INTO note_photos VALUES (?, ?, ?)', (ident, note, pos))

    def query_photo_ids(self, note):
        return self.db.execute(
            'SELECT id FROM note_photos WHERE note_id=? ORDER BY position', (note,)).fetchall()

    def test_pin_pair_and_guest_mode(self):
        self.assertEqual((None, None), self.db.execute(
            'SELECT pin_id, pin_label FROM notes WHERE id=?', ('note-a',)).fetchone())
        self.assertEqual(('p01', 'West Lake'), self.db.execute(
            'SELECT pin_id, pin_label FROM notes WHERE id=?', ('note-b',)).fetchone())
        with self.assertRaises(sqlite3.IntegrityError):
            self.add_note('note-c', pin=('orphan-id', None))
        self.assertNotIn('account_id', [row[1] for row in self.db.execute('PRAGMA table_info(notes)')])

    def test_photo_position_and_identity_constraints(self):
        self.add_photo('a-last', 'note-a', 5)
        self.add_photo('a-first', 'note-a', 0)
        self.add_photo('b-first', 'note-b', 0)
        self.assertEqual([('a-first',), ('a-last',)], self.query_photo_ids('note-a'))
        for identifier, note, pos in [
            ('overflow', 'note-a', 6), ('negative', 'note-a', -1),
            ('other', 'note-a', 5), ('a-first', 'note-b', 1),
            ('unknown', 'not-a-note', 0),
        ]:
            with self.subTest(identifier=identifier), self.assertRaises(sqlite3.IntegrityError):
                self.add_photo(identifier, note, pos)

    def test_photo_transaction_rolls_back_and_delete_cascades(self):
        self.add_photo('a-old', 'note-a', 0)
        self.add_photo('b-old', 'note-b', 0)
        self.db.commit()
        with self.assertRaises(sqlite3.IntegrityError), self.db:
            self.db.execute('UPDATE notes SET title=? WHERE id=?', ('changed', 'note-a'))
            self.db.execute('DELETE FROM note_photos WHERE note_id=?', ('note-a',))
            self.add_photo('b-old', 'note-a', 0)
        self.assertEqual([('a-old',)], self.query_photo_ids('note-a'))
        self.assertEqual(('title',), self.db.execute(
            'SELECT title FROM notes WHERE id=?', ('note-a',)).fetchone())
        self.db.execute('DELETE FROM notes WHERE id=?', ('note-a',))
        self.assertEqual([], self.query_photo_ids('note-a'))
        self.assertEqual([('b-old',)], self.query_photo_ids('note-b'))

    def test_imported_notes_cannot_have_local_map_pins(self):
        self.db.execute(
            'INSERT INTO notes(id,title,body,created_at,updated_at,imported,received_place) '
            'VALUES(?,?,?,?,?,1,?)', ('received', '游记', '正文', 1, 1, '西湖'))
        self.assertEqual((1, '西湖', None), self.db.execute(
            'SELECT imported,received_place,pin_id FROM notes WHERE id=?', ('received',)).fetchone())
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("UPDATE notes SET pin_id='other',pin_label='place' WHERE id='received'")
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("UPDATE notes SET received_place='place' WHERE id='note-a'")
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("UPDATE notes SET imported=2 WHERE id='note-a'")
        changed = self.db.execute("UPDATE notes SET title='edited' WHERE id=? AND imported=0", ('received',))
        self.assertEqual(0, changed.rowcount)

    def test_v1_upgrade_preserves_notes_pins_and_photos(self):
        with sqlite3.connect(':memory:') as old:
            old.execute('PRAGMA foreign_keys=ON')
            for ddl in SCHEMA[:3]:
                old.execute(ddl)
            old.execute('INSERT INTO notes VALUES (?,?,?,?,?,?,?)',
                        ('legacy', '原笔记', '正文', 'prior-pin', '灵隐', 1, 2))
            old.execute('INSERT INTO note_photos VALUES (?,?,?)', ('legacy-photo', 'legacy', 0))
            for ddl in SCHEMA[3:]:
                old.execute(ddl)
            self.assertEqual(('原笔记', '正文', 'prior-pin', '灵隐', 0, None), old.execute(
                'SELECT title,body,pin_id,pin_label,imported,received_place FROM notes').fetchone())
            self.assertEqual(('legacy-photo', 'legacy', 0),
                             old.execute('SELECT * FROM note_photos').fetchone())

    def test_list_sorted_by_update(self):
        self.assertEqual([('note-b',), ('note-a',)], self.db.execute(
            'SELECT id FROM notes ORDER BY updated_at DESC, id DESC').fetchall())
        self.db.execute('UPDATE notes SET updated_at=? WHERE id=?', (3, 'note-a'))
        self.assertEqual([('note-a',), ('note-b',)], self.db.execute(
            'SELECT id FROM notes ORDER BY updated_at DESC, id DESC').fetchall())


if __name__ == '__main__':
    unittest.main()
