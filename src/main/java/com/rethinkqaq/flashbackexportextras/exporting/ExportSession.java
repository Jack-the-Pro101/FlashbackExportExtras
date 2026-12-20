/*
 * Flashback Export Extras
 * Copyright (C) RethinkQAQ
 *
 * This file is part of Flashback Export Extras.
 *
 * Flashback Export Extras is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * Flashback Export Extras is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser
 * General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License along
 * with Flashback Export Extras. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: LGPL-3.0-or-later
 */
package com.rethinkqaq.flashbackexportextras.exporting;

/** One render-thread session, also visible to the output worker. */
public final class ExportSession {
    public enum State { PREPARING, RUNNING, DRAINING, COMPLETED, CANCELLED, FAILED }
    public final ExportRequest request;
    private volatile State state = State.PREPARING;

    public ExportSession(ExportRequest request) { this.request = request; }
    public State state() { return state; }
    public boolean cancelled() { return state == State.CANCELLED; }
    public void start() { transition(State.PREPARING, State.RUNNING); }
    public void drain() { transition(State.RUNNING, State.DRAINING); }
    public void complete() { transition(State.DRAINING, State.COMPLETED); }
    public void cancel() { if (state == State.RUNNING || state == State.DRAINING) state = State.CANCELLED; }
    public void fail() { if (!cancelled() && state != State.COMPLETED) state = State.FAILED; }

    /** A cancelled job can still fail to shut down its native encoders. */
    public void failShutdown() { if (state != State.COMPLETED) state = State.FAILED; }

    private void transition(State from, State to) {
        if (cancelled()) return;
        if (state != from) throw new IllegalStateException("Invalid export transition " + state + " -> " + to);
        state = to;
    }
}
