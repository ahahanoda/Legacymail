package io.github.ahahanoda.legacymail.ui;

import java.util.ArrayList;
import java.util.List;

/** What the message screen did, so that the list can follow without reloading. */
final class Changes {
    static final int SEEN = 1;
    static final int UNSEEN = 2;
    static final int FLAG = 3;
    static final int UNFLAG = 4;
    static final int REMOVED = 5;

    static final class Change {
        int account;
        String folder;
        long uid;
        int type;
    }

    private static final List<Change> pending = new ArrayList<Change>();

    private Changes() {
    }

    static synchronized void add(int account, String folder, long uid, int type) {
        Change c = new Change();
        c.account = account;
        c.folder = folder;
        c.uid = uid;
        c.type = type;
        pending.add(c);
    }

    static synchronized List<Change> take() {
        List<Change> r = new ArrayList<Change>(pending);
        pending.clear();
        return r;
    }
}
