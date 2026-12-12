package com.example.travelguide.notes;

import java.util.Set;

/**
 * Which copied note-photo files the 24h orphan prune may consider
 * (issue #226), kept pure for host tests. A file is a candidate only
 * when it is older than the cutoff, carries a photo-id name, and is
 * not referenced by the draft being restored (or a pending save).
 * Whether a saved note references it is still checked against the
 * database by {@code NotesStore.deleteUnattachedPhoto} before any
 * deletion, so persisted photos are never pruned here.
 */
final class OrphanPhotoPrune {
    private OrphanPhotoPrune() {}

    /** Photo id to consider pruning, or null to leave the file alone. */
    static String candidateId(String fileName, long lastModified, long cutoff,
                              Set<String> keepIds) {
        if (fileName == null || lastModified >= cutoff) return null;
        String baseName = fileName.endsWith(".new") || fileName.endsWith(".bak")
                ? fileName.substring(0, fileName.length() - 4) : fileName;
        if (!baseName.endsWith(".jpg")) return null;
        String id = baseName.substring(0, baseName.length() - 4);
        if (!id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) return null;
        if (keepIds != null && keepIds.contains(id)) return null;
        return id;
    }
}
