# Git workflow

Use `main` as the sole development branch. The owner wants a single branch both
locally and on GitHub. Do not create another branch unless the owner explicitly
requests it. Preserve agreed milestones with tags on `main`.

## Android versioning

Keep meeting-assistant updates on **0.2.x**. Transcript recovery follows the
[0.2.12 milestone](docs/android-v0.2.12.md) as **0.2.13** (version code **15**).
Reserve **0.3.x** for the combined Android app with Reading, Meeting and Library.
Increase the version code for each published update.
Keep the existing package and publisher for in-place updates. Desktop versions
are independent.
