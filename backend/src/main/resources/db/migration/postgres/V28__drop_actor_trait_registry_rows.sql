-- Drops the registry entries of the retired actor trait event, which the registry scan would otherwise keep listing.
DELETE FROM property_definitions WHERE event_name = 'prism.actor_traits';
DELETE FROM event_definitions WHERE event_name = 'prism.actor_traits';
