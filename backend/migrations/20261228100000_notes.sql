-- A deleted note keeps its row, so nothing can bring it back by accident. Its text is erased
-- after 30 days.
CREATE TABLE notes (
    id uuid PRIMARY KEY,
    workspace_id uuid NOT NULL REFERENCES workspaces ON DELETE CASCADE,
    title text NOT NULL,
    body text,
    pinned boolean NOT NULL DEFAULT false,
    version bigint NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz
);

CREATE INDEX notes_workspace ON notes (workspace_id, id DESC) WHERE deleted_at IS NULL;
