# Filter review: origin and licence

The Kotlin files in this folder, `engine/uavlog/filterdata.py` and `tools/webtools_oracle/oracle.js`
are derived from, or run against, ArduPilot WebTools (https://github.com/ArduPilot/WebTools),
commit `3e58f09a3bb01bae2160f170f41a16a75239057c`, mainly `FilterReview/`. The parity test sources and the screens built on this code
carry the same identifier.

WebTools is licensed under the GNU General Public License, version 3. These files are provided under the
same licence (SPDX: GPL-3.0-only, as marked in each file); the licence text is in `COPYING`.
The original work is by the ArduPilot WebTools contributors. It was translated to Kotlin and Python and
changed for this application in December 2026.

No licence has been added or changed for the rest of this repository. Distributing an APK that
includes this module means distributing a work combined with GPL-3.0 code, so the distribution has to
meet GPL-3.0, including offering the corresponding source. Decide this before releasing the app.
This note is not legal advice.
