# Changelog

## What's new
- Single Google Drive file downloads: handles Drive's virus-scan page and shows the real reason when Drive refuses
- Drive folder: each failed file now shows the reason (download limit, sign-in needed ...)
- New: see the progress of every video in a playlist or Drive folder (tap "show all" on the download)
- Google Drive folders: failed files are retried and reported by name instead of being skipped silently; big files with the virus-scan page are supported
- Sharing many Google Drive files at once now downloads all of them (each file separately); single Drive file links download directly too
- Google Drive folder: files are downloaded directly from Drive, so any file type works (not only videos)
- Private Google Drive folders: sign in to Google in the app browser, then paste the folder link; the browser no longer shows up as a WebView so Google allows sign-in
- Google Drive folder: tries several request styles because Google changed its private API
- Google Drive folder: better request to Drive and a clear error message when it refuses
- Fixed the "expected string or bytes-like object" error when pasting a Google Drive folder link
- New: paste a Google Drive folder link to download all its files, including sub-folders (public folders), saved under "Google Drive"
- New: "Open folder" and "Copy file path" in the menu of a finished download
- Pause then Resume continues from where it stopped (progress no longer jumps back)
- If the chosen save folder can't be used, the file is saved in Downloads/MotionDownloader instead of failing
- Retry after a failed download continues from where it stopped
- File names are now just the video name: no playlist numbers, and long names are kept longer
- Fixed "File name too long" (Errno 36) for long or Bangla titles
- Rename option: in the download pop-up and result screen, and in Downloads (menu > Rename) while waiting, downloading or after it is done
- New app icon
- Browser settings now take effect (pages reload after you close Settings); more options: video full screen, address bar at the bottom, swipe tabs, quick buttons, full screen mode and more
- Browser settings (three-dot menu > Settings): search engine, homepage, desktop site, dark mode, text size, cookies, clear data, ad block and more
- Dark mode: text is visible again
- Ad blocker: tapping a link no longer opens an ad instead
- Browser: ad blocker (ads, trackers and pop-ups); switch it on or off in the three-dot menu
- Browser button is now at the top left of Home; the bottom bar hides while browsing
- Browser menu: new "Return to home screen"; the back button also leaves the browser
- New soft design: pastel cards, rounded shapes, new bottom bar and Home screen
- YouTube links are analysed much faster, and the same link opens instantly the second time
- Browser: website pop-ups at the bottom are no longer hidden by the bottom bar
- Home: Recent download card at the bottom, thinner curved bands
- Browser: page header no longer hidden under the curve
- Updates: no more checking every 15 minutes (instant push, or every 6 hours without it)
- Faster link analysis (playlist and video are read at the same time)
- Browser: page now runs under the curved top and bottom bands
- Browser: new Home button in the top bar
- New look: light blue and dark navy colours with the MD logo
- Browser bar moved to the top, with a new start page
- New Home screen: Paste Link and analyze buttons
- Floating bottom bar with smooth animation
- Update check every 15 minutes

## Earlier
- Download queue, pause and resume, in-app browser, in-app updates
