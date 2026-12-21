"""Local API starter. Configure TLS, rate limiting and backups before deployment."""
import hashlib
import os
import secrets
import sqlite3
import time
from flask import Flask, abort, g, jsonify, request
from werkzeug.security import check_password_hash, generate_password_hash

app = Flask(__name__)
app.config.update(DATABASE=os.getenv("APP_DB", "service.db"), MAX_CONTENT_LENGTH=65536)


def db():
    if "db" not in g:
        g.db = sqlite3.connect(app.config["DATABASE"])
        g.db.row_factory = sqlite3.Row
        g.db.executescript("""
            CREATE TABLE IF NOT EXISTS users(id INTEGER PRIMARY KEY, name TEXT UNIQUE, digest TEXT);
            CREATE TABLE IF NOT EXISTS sessions(digest TEXT PRIMARY KEY, owner INTEGER, expires INTEGER);
            CREATE TABLE IF NOT EXISTS items(id INTEGER PRIMARY KEY, owner INTEGER, title TEXT);
        """)
    return g.db


@app.teardown_appcontext
def close(_error):
    handle = g.pop("db", None)
    if handle is not None:
        handle.close()


def field(key, minimum=1, maximum=150):
    body = request.get_json()
    value = body.get(key) if isinstance(body, dict) else None
    if not isinstance(value, str) or not minimum <= len(value) <= maximum or not value.strip():
        abort(400)
    return value


def fingerprint(raw):
    return hashlib.sha256(raw.encode()).hexdigest()


def session():
    header = request.headers.get("Authorization", "")
    if not header.startswith("Bearer "):
        abort(401)
    row = db().execute("SELECT * FROM sessions WHERE digest=? AND expires>?",
                       (fingerprint(header[7:]), int(time.time()))).fetchone()
    if row is None:
        abort(401)
    return row


@app.post("/register")
def register():
    name, phrase = field("username", 3, 64), field("password", 12, 256)
    try:
        with db() as conn:
            conn.execute("INSERT INTO users(name,digest) VALUES(?,?)", (name, generate_password_hash(phrase)))
    except sqlite3.IntegrityError:
        abort(409)
    return {"created": True}, 201


@app.post("/login")
def login():
    name, phrase = field("username", 3, 64), field("password", 12, 256)
    user = db().execute("SELECT * FROM users WHERE name=?", (name,)).fetchone()
    if user is None or not check_password_hash(user["digest"], phrase):
        abort(401)
    raw = secrets.token_urlsafe(32)
    with db() as conn:
        conn.execute("DELETE FROM sessions WHERE expires<=?", (int(time.time()),))
        conn.execute("INSERT INTO sessions VALUES(?,?,?)", (fingerprint(raw), user["id"], int(time.time()) + 3600))
    return {"access_token": raw, "expires_in": 3600}, 200, {"Cache-Control": "no-store"}


@app.post("/logout")
def logout():
    with db() as conn:
        conn.execute("DELETE FROM sessions WHERE digest=?", (session()["digest"],))
    return "", 204


@app.route("/items", methods=["GET", "POST"])
def collection():
    owner = session()["owner"]
    if request.method == "POST":
        with db() as conn:
            cursor = conn.execute("INSERT INTO items(owner,title) VALUES(?,?)", (owner, field("title")))
        return {"id": cursor.lastrowid}, 201
    rows = db().execute("SELECT id,title FROM items WHERE owner=? ORDER BY id DESC LIMIT 100", (owner,))
    return jsonify([dict(row) for row in rows])


@app.route("/items/<int:key>", methods=["PUT", "DELETE"])
def change(key):
    owner = session()["owner"]
    with db() as conn:
        if request.method == "PUT":
            cursor = conn.execute("UPDATE items SET title=? WHERE owner=? AND id=?", (field("title"), owner, key))
        else:
            cursor = conn.execute("DELETE FROM items WHERE owner=? AND id=?", (owner, key))
        if not cursor.rowcount:
            abort(404)
    return "", 204


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=8080)
