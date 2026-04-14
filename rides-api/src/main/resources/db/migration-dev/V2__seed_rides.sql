INSERT INTO rides (name, description, status, min_height_cm)
VALUES
  ('Thunderclaw', 'Steel inverted coaster with four inversions over a canyon.', 'OPEN', 140),
  ('Starfall Express', 'Hypercoaster launching riders through a galaxy-themed tunnel.', 'OPEN', 130),
  ('Viper Strike', 'Compact launch coaster with a beyond-vertical drop.', 'OPEN', 120),
  ('Whirlpool Racer', 'Spinning coaster navigating tight turns above a lagoon.', 'OPEN', 120),
  ('Avalanche Run', 'Family bobsled coaster winding through icy mountain scenery.', 'OPEN', 100),
  ('Haunted Hollow', 'Indoor dark ride through a spooky enchanted forest.', 'OPEN', 0),
  ('Jungle Drift', 'Leisurely boat ride past animatronic jungle creatures.', 'OPEN', 0),
  ('Firefly Trail', 'Gentle coaster weaving through glowing lantern gardens.', 'OPEN', 90),
  ('Sky Plunge', 'Drop tower with panoramic views and a freefall finish.', 'MAINTENANCE', 110),
  ('Cloud Gliders', 'Suspended family ride soaring above treetops and waterfalls.', 'OPEN', 95)
ON CONFLICT (name) DO NOTHING;
