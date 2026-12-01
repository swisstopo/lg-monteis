-- Recipients of the alarms of Closely monitored sensor parameters (MON-246): one global list
-- only keycloak user ids, no "list saved" marker: an empty table = nobody.
-- rows of users who lost the Monteis-Admin role stay, filtered on read.
-- RLS allows global editors too: the API is Monteis-Admin only (filter chain).

CREATE TABLE closely_monitored_recipient
(
    user_id UUID PRIMARY KEY
);

ALTER TABLE closely_monitored_recipient ENABLE ROW LEVEL SECURITY;

CREATE POLICY closely_monitored_recipient_read ON closely_monitored_recipient FOR SELECT
    USING (can_read_all_experiments());
CREATE POLICY closely_monitored_recipient_insert ON closely_monitored_recipient FOR INSERT
    WITH CHECK (can_write_all_experiments());
CREATE POLICY closely_monitored_recipient_delete ON closely_monitored_recipient FOR DELETE
    USING (can_write_all_experiments());
