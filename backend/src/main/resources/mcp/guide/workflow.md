# Workflow

Work in this order. Skipping the first steps is the main cause of dashboards that validate but show nothing.

1. **Find the project.** `list_projects` gives the project id every other tool takes. A project with `archived` or `internal` set cannot be changed. `type` (such as `generic`, `web` or `minecraft`) describes what the project tracks; it does not change which events or metrics exist, so discover those as below.
2. **Discover the data.**
   - `list_event_names` returns the events that exist. Use only these names. For metrics, `list_metrics` returns the metrics with their kind, then `list_metric_labels` and `list_label_values` the labels.
   - `list_event_properties` (with `eventName`) returns the property keys and their types. Only `number` properties can be summed, averaged or used for percentiles. Group by `string` properties.
   - `list_property_values` returns the values a property really has, for filters and variable defaults.
   - If something you need is not there, say so. Do not invent it. New names and keys can take a few minutes to appear.
3. **Read the guide** topics you need: queries, aggregations and recipes cover most work.
4. **Look at what exists.** `list_dashboards`, then `get_dashboard` (an outline). Ask for the full definition only when you need exact queries.
5. **Build one panel at a time** and run `preview_panel` on each. A panel is good when it returns data and the numbers make sense for the question. If the result is empty, read the hints.
6. **Validate the whole dashboard** with `validate_dashboard`. It returns every problem at once, each with a path and the guide topic to read.
7. **Save.** Run the write with `dryRun` true first and check what it returns, then repeat without it.
   - `create_dashboard` with no definition starts from a one-panel starter. `duplicate_dashboard` copies one.
   - `edit_dashboard` takes a list of operations (`add_panel`, `update_panel`, `move_panel`, `remove_panel`, `add_row`, `set_row_collapsed`, `set_time`, `set_refresh`, `set_variables`, `rename`). They run in order and are checked once; if any is wrong, nothing is saved. Leave out `grid` on `add_panel` and the server sizes and places the panel. `update_panel` takes a merge patch: send only the keys that change, and `null` removes a key.
   - `update_dashboard` replaces the whole definition and `restore_revision` brings back an older one. Dashboards cannot be deleted here.
   - Always send the `expectedVersion` you just read. If the version is stale, read the dashboard again and redo the change.
   - A failed write lists every problem with its path and the guide topic to read. Fix them all, then send the whole call again.
   - The result has the new version, the revision number, the outline, the path of the dashboard in the app and warnings, such as a panel that returned no data.

Keep dashboards small and readable: one question per panel, a row per theme, the most important numbers at the top.
