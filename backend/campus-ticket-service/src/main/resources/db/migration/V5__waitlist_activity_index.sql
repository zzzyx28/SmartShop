-- Activity-scoped queue checks: updateWithTiers and deleteActivity count WAITING rows by activity.
ALTER TABLE waitlist
  ADD INDEX idx_waitlist_activity (activity_id, status);
