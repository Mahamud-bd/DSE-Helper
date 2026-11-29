#!/usr/bin/env python3
"""Upload the built DSE Helper APK to the shared Google Drive folder.

Reads a Google service-account JSON from the GOOGLE_DRIVE_CREDENTIALS
environment variable (set from the GitHub secret of the same name).
If a file named DSE-Helper.apk already exists in the folder, its content
is replaced (same file ID, so the download link never changes).
Otherwise the file is created in the folder.
"""
import json
import os
import sys

from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

FOLDER_ID = "1YNjG257gnszkNaLipigi2N3hLYyDkxOZ"
FILE_NAME = "DSE-Helper.apk"


def main():
    apk_path = sys.argv[1]
    creds_info = json.loads(os.environ["GOOGLE_DRIVE_CREDENTIALS"])
    creds = service_account.Credentials.from_service_account_info(
        creds_info, scopes=["https://www.googleapis.com/auth/drive"]
    )
    svc = build("drive", "v3", credentials=creds)

    found = (
        svc.files()
        .list(
            q="name='%s' and '%s' in parents and trashed=false" % (FILE_NAME, FOLDER_ID),
            fields="files(id,name)",
        )
        .execute()
        .get("files", [])
    )
    media = MediaFileUpload(
        apk_path, mimetype="application/vnd.android.package-archive", resumable=True
    )
    if found:
        file_id = found[0]["id"]
        svc.files().update(fileId=file_id, media_body=media).execute()
        print("Updated existing Drive file:", file_id)
    else:
        created = (
            svc.files()
            .create(
                body={"name": FILE_NAME, "parents": [FOLDER_ID]},
                media_body=media,
                fields="id",
            )
            .execute()
        )
        file_id = created["id"]
        print("Created new Drive file:", file_id)

    try:
        svc.permissions().create(
            fileId=file_id, body={"type": "anyone", "role": "reader"}
        ).execute()
        print("Sharing set: anyone with the link can view.")
    except Exception as e:
        print("Sharing step skipped (probably already shared):", e)

    print(
        "Download link: https://drive.usercontent.google.com/download?id=%s&export=download"
        % file_id
    )


if __name__ == "__main__":
    main()
