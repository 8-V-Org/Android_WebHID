#!/usr/bin/env python3
"""Publish or inspect an Android_WebHID .aab on Google Play via Android Publisher API v3."""

import argparse
import os
import sys
from pathlib import Path

from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

SCOPES = ["https://www.googleapis.com/auth/androidpublisher"]


def main() -> int:
    parser = argparse.ArgumentParser(description="Android_WebHID Google Play Publisher v3")
    parser.add_argument("--package", default="org.eightv.webhid")
    parser.add_argument("--aab", default="app/build/outputs/bundle/release/app-release.aab")
    parser.add_argument("--track", default="internal")
    parser.add_argument("--status", choices=["draft", "completed"], default="draft")
    parser.add_argument("--notes", default="Automated release via Android Publisher API v3.")
    parser.add_argument(
        "--service-account",
        default=os.environ.get("PLAY_SERVICE_ACCOUNT_JSON") or "",
    )
    parser.add_argument(
        "--check-only",
        action="store_true",
        help="Verify credentials and read current track state without uploading or committing.",
    )
    args = parser.parse_args()

    sa_path = Path(args.service_account)
    if not sa_path.is_file():
        print(f"ERROR: Service account JSON not found: {sa_path}", file=sys.stderr)
        return 1

    creds = service_account.Credentials.from_service_account_file(str(sa_path), scopes=SCOPES)
    service = build("androidpublisher", "v3", credentials=creds, cache_discovery=False)

    edit = service.edits().insert(body={}, packageName=args.package).execute()
    edit_id = edit["id"]
    print(f"Opened Play edit {edit_id} for {args.package}")

    if args.check_only:
        track_info = service.edits().tracks().get(
            packageName=args.package, editId=edit_id, track=args.track
        ).execute()
        print(f"Track '{args.track}' releases: {track_info.get('releases', [])}")
        service.edits().delete(packageName=args.package, editId=edit_id).execute()
        print("Read-only check succeeded; deleted temporary edit.")
        return 0

    aab_path = Path(args.aab)
    if not aab_path.is_file():
        print(f"ERROR: AAB file not found: {aab_path}", file=sys.stderr)
        service.edits().delete(packageName=args.package, editId=edit_id).execute()
        return 1

    media = MediaFileUpload(str(aab_path), mimetype="application/octet-stream", resumable=True)
    bundle = service.edits().bundles().upload(
        packageName=args.package, editId=edit_id, media_body=media
    ).execute()
    version_code = bundle["versionCode"]
    print(f"Uploaded AAB: versionCode={version_code}, sha256={bundle.get('sha256')}")

    service.edits().tracks().update(
        packageName=args.package,
        editId=edit_id,
        track=args.track,
        body={
            "releases": [
                {
                    "versionCodes": [str(version_code)],
                    "status": args.status,
                    "releaseNotes": [{"language": "en-US", "text": args.notes}],
                }
            ]
        },
    ).execute()

    committed = service.edits().commit(packageName=args.package, editId=edit_id).execute()
    print(f"Committed edit {committed['id']} to track '{args.track}' (status={args.status}).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
