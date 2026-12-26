-- A file sent in a mentorship request's chat was only named in the message text ("Dosya paylaşıldı: <name>"), so
-- nobody could open it. The message now holds the file. Deleting the file leaves the message, without it.
SET LOCAL lock_timeout = '5s';

ALTER TABLE mentorship_request_message
    ADD COLUMN document_id UUID REFERENCES stored_document (id) ON DELETE SET NULL;

CREATE INDEX idx_mentorship_request_message_document ON mentorship_request_message (document_id);

-- The files already sent: the chat stored the file right before it posted the message, by the same person and under
-- the name in the text. A message that fits more than one file is left alone, so none is linked to the wrong one.
UPDATE mentorship_request_message message
SET document_id = sent.document_id
FROM (
    SELECT candidate.id AS message_id, (ARRAY_AGG(document.id))[1] AS document_id
    FROM mentorship_request_message candidate
    JOIN stored_document document
        ON document.user_id = candidate.author_id
        AND document.kind = 'other'
        AND document.meeting_id IS NULL
        AND candidate.body = 'Dosya paylaşıldı: ' || document.original_filename
        AND document.created_at BETWEEN candidate.created_at - INTERVAL '2 minutes'
            AND candidate.created_at + INTERVAL '5 seconds'
    GROUP BY candidate.id
    HAVING COUNT(*) = 1
) sent
WHERE message.id = sent.message_id;
