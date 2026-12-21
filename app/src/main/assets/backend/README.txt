# Private items service

Run these commands from this directory.

    python -m pip install -r requirements.txt
    python -m unittest discover
    python server.py

Send JSON username and password (12 or more characters) to POST /register and POST /login.
Set Authorization to Bearer followed by the returned access_token. GET /items lists your items.
POST /items and PUT /items/{id} accept JSON with a title. DELETE /items/{id} removes one.
POST /logout invalidates the session. Sessions expire in one hour.

Use a disposable database during development. Keep APP_DB outside the repository.
Review the deployment example, dependency versions, TLS, backups, account recovery, monitoring,
request limits and rate limiting before hosting. No cloud service is provisioned automatically.
