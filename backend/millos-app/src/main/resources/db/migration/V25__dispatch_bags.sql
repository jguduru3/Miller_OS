-- Bags on each dispatch line, so hamali loading claims can be checked against what left the mill (as unloading is checked
-- against the gate). Optional for lines dispatched before this release and for clients that do not send it; when given,
-- the bag weight it implies must be a real bag (10 to 100 kg).
ALTER TABLE dispatch_line ADD COLUMN bags int
  CONSTRAINT dispatch_line_bags CHECK (bags IS NULL OR (bags > 0 AND qty_mt * 1000 / bags BETWEEN 10 AND 100));
