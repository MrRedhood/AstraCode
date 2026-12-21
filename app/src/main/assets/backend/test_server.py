import os
import secrets
import tempfile
import unittest
from server import app


class ApiTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        app.config.update(TESTING=True, DATABASE=os.path.join(folder.name, "test.db"))
        self.client = app.test_client()

    def account(self, username):
        data = dict(username=username, password=secrets.token_hex(16))
        self.assertEqual(self.client.post("/register", json=data).status_code, 201)
        response = self.client.post("/login", json=data)
        return {"Authorization": "Bearer " + response.get_json()["access_token"]}

    def test_logout(self):
        self.assertEqual(self.client.get("/items").status_code, 401)
        user = self.account("alice")
        self.assertEqual(self.client.post("/logout", headers=user).status_code, 204)
        self.assertEqual(self.client.get("/items", headers=user).status_code, 401)

    def test_private_items(self):
        one, two = self.account("alice"), self.account("bob")
        item = self.client.post("/items", headers=one, json={"title": "Example"}).get_json()["id"]
        path = "/items/" + str(item)
        self.assertEqual(self.client.get("/items", headers=two).get_json(), [])
        self.assertEqual(self.client.delete(path, headers=two).status_code, 404)
        self.assertEqual(self.client.put(path, headers=one, json={"title": "New"}).status_code, 204)
        self.assertEqual(self.client.delete(path, headers=one).status_code, 204)
