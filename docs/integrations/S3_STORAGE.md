# Document storage on S3

Port: `platform.integration.api.DocumentStoragePort` · Adapters: `EncryptedFileSystemStorageAdapter` (default),
`S3StorageAdapter` · Selected by `DOCUMENT_STORAGE_MODE` (`filesystem` | `s3`).

Every stored file goes through this port: uploaded KYC / loan documents, generated PDFs (KFS, sanction letter,
agreement, DP note, NOC), eSign PDFs, report CSVs and raw bureau reports.

## What the S3 adapter does

* **Encrypted before upload.** Each blob is AES-256-GCM encrypted with the PII key (`PII_ENCRYPTION_KEY`) in the
  application, exactly like the filesystem adapter. The bucket only ever holds ciphertext; tampering is detected on
  read. Losing the PII key means losing the documents: keep it in the same vault as the database backups.
* **Same keys.** Object name = `S3_PREFIX` + `ab/cd/<uuid>.bin` (the key stored in `doc_document.storage_key`).
  Keys are random, never derived from customer data. Only keys of that form are read.
* **Write-once.** Nothing in the application deletes or overwrites a document.
* **Start-up check.** The bucket is checked when the application starts (`HeadBucket`); a wrong bucket, region,
  endpoint or key stops the start with a clear message instead of failing on the first upload.
* **Any S3-compatible store.** AWS S3 (leave `S3_ENDPOINT` empty) or MinIO, SeaweedFS, Ceph, the bank's object
  storage (set `S3_ENDPOINT` and `S3_PATH_STYLE=true`).

## Settings

| Setting | Env | Value |
|---|---|---|
| `secureedge.integration.storage.mode` | `DOCUMENT_STORAGE_MODE` | `filesystem` (default) / `s3` |
| `...storage.s3.bucket` | `S3_BUCKET` | bucket name (create it first) |
| `...storage.s3.region` | `S3_REGION` | `ap-south-1` (Mumbai; keep data in India) |
| `...storage.s3.endpoint` | `S3_ENDPOINT` | empty for AWS; e.g. `https://objects.bank.local` |
| `...storage.s3.path-style` | `S3_PATH_STYLE` | `false` for AWS, `true` for most S3-compatible stores |
| `...storage.s3.access-key` / `secret-key` | `S3_ACCESS_KEY` / `S3_SECRET_KEY` | empty = IAM role of the server (preferred on AWS) |
| `...storage.s3.prefix` | `S3_PREFIX` | `documents/` |
| `...storage.s3.fallback-to-directory` | `S3_FALLBACK_TO_DIRECTORY` | `true` only while existing files are copied |

On a developer laptop put them in `config/application-local.yml` (git-ignored). Never commit the keys.

## Bucket set-up (AWS)

1. Create the bucket in `ap-south-1`. Keep **Block all public access** on.
2. Turn on **default encryption** (SSE-S3 or SSE-KMS) and **versioning** (this is the document backup: an
   overwritten or deleted object can be restored).
3. IAM policy for the application (role or user), nothing more:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {"Effect": "Allow", "Action": ["s3:ListBucket"], "Resource": "arn:aws:s3:::<bucket>"},
    {"Effect": "Allow", "Action": ["s3:GetObject", "s3:PutObject"], "Resource": "arn:aws:s3:::<bucket>/documents/*"}
  ]
}
```

## Moving existing documents from the server disk

The files under `DOCUMENT_STORAGE_DIR` are already encrypted and named by their key, so they are copied as they are:

1. Deploy with `DOCUMENT_STORAGE_MODE=s3` and `S3_FALLBACK_TO_DIRECTORY=true`. New documents go to the bucket;
   old ones are still read from the disk.
2. Copy: `aws s3 sync /var/lib/secureedge/documents s3://<bucket>/documents/` (or the store's own tool, e.g.
   `mc mirror`). Run it again until nothing is left to copy.
3. Set `S3_FALLBACK_TO_DIRECTORY=false` and redeploy. Keep the old directory until a backup restore has been tested.

## Backups

In `s3` mode the documents are no longer in the documents volume, so `deploy/scripts/backup-db.sh` covers only the
database: document backup is the bucket's versioning (and, if required, replication to a second bucket). The
database and the bucket must be restored to the same point in time.

## Local and tests

Locally keep `mode: filesystem` unless you are testing S3. The tests run the adapter against Adobe S3Mock in Docker
(`S3StorageAdapterTest`, `S3StorageIntegrationTest`): round trip, ciphertext only in the bucket, key checks, the
read fallback and the start-up check. (MinIO no longer publishes free Docker images; S3Mock or SeaweedFS work as
local S3 stand-ins.)
