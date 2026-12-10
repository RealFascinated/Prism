# Workflow

Work in this order. Skipping the first steps is the main cause of dashboards that validate but show nothing.

1. **Find the project.** `list_projects` gives the project id every other tool takes. A project with `archived` or `internal` set cannot be changed.
2. **Discover the data.**
   - `list_event_names` returns the events that exist. Use only these names.
   - `list_event_properties` (with `event_name`) returns the property keys and their types. Only `number` properties can be summed, averaged or used for percentiles. Group by `string` properties.
   - `list_property_values` returns the values a property really has, for filters and variable defaults.
   - If something you need is not there, say so. Do not invent it. New names and keys can take a few minutes to appear.
3. **Read the guide** topics you need: queries, aggregations and recipes cover most work.
4. **Look at what exists.** `list_dashboards`, then `get_dashboard` (an outline). Ask for the full definition only when you need exact queries.
5. **Build one panel at a time** and run `preview_panel` on each. A panel is good when it returns data and the numbers make sense for the question. If the result is empty, read the hints.
6. **Validate the whole dashboard** with `validate_dashboard`. It returns every problem at once, each with a path and the guide topic to read.
7. **Save.** When editing an existing dashboard, always send the version you just read. If the version is stale, read the dashboard again and redo the change.

Keep dashboards small and readable: one question per panel, a row per theme, the most important numbers at the top.
