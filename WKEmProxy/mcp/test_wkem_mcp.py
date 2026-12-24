"""python test_wkem_mcp.py

Runs wkem_mcp.py as a subprocess against fake bridges. With WKEM_REAL_SERVER_PORT set it also runs against a real
server that has a player called Guest online.
"""
import json
import os
import socket
import subprocess
import sys
import threading
import time
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("wkem_mcp.py")


class FakeBridge:
    """Answers with the request itself, or whatever `answers` has for the method"""

    def __init__(self, port=0):
        self.answers, self.requests, self.connections = {}, [], []
        self.listener = socket.socket()
        self.listener.bind(("127.0.0.1", port))
        self.listener.listen()
        self.port = self.listener.getsockname()[1]
        threading.Thread(target=self._accept, daemon=True).start()

    def _accept(self):
        while True:
            try:
                connection, _ = self.listener.accept()
            except OSError:
                return
            self.connections.append(connection)
            threading.Thread(target=self._serve, args=(connection,), daemon=True).start()

    def _serve(self, connection):
        try:
            for line in connection.makefile("rb"):
                request = json.loads(line)
                self.requests.append(request)
                answer = self.answers.get(request["method"], {"echo": request})
                if callable(answer):
                    answer = answer(request)
                if answer is None:
                    continue
                if answer == "close":
                    connection.shutdown(socket.SHUT_RDWR)
                    return
                if not isinstance(answer, bytes):
                    answer = json.dumps({"id": request["id"], "result": answer}).encode()
                connection.sendall(answer + b"\n")
        except OSError:
            pass

    def close(self):
        self.listener.close()
        for c in self.connections:
            try:
                c.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            c.close()


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class Mcp:
    def __init__(self, server_port, client_port, timeout=1.0):
        self.process = subprocess.Popen(
            [sys.executable, str(SCRIPT), "--server-port", str(server_port), "--client-port", str(client_port), "--timeout", str(timeout)],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        self.next_id = 1

    def raw(self, line: bytes):
        self.process.stdin.write(line + b"\n")
        self.process.stdin.flush()
        reply = self.process.stdout.readline()
        assert reply.endswith(b"\n") and not reply.endswith(b"\r\n"), reply
        return json.loads(reply)

    def request(self, method, params=None):
        self.next_id += 1
        reply = self.raw(json.dumps({"jsonrpc": "2.0", "id": self.next_id, "method": method, "params": params or {}}).encode())
        assert reply["id"] == self.next_id and reply["jsonrpc"] == "2.0", reply
        return reply

    def notify(self, method):
        self.process.stdin.write(json.dumps({"jsonrpc": "2.0", "method": method}).encode() + b"\n")
        self.process.stdin.flush()

    def call(self, name, **arguments):
        """(text, is it an error)"""
        result = self.request("tools/call", {"name": name, "arguments": arguments})["result"]
        return result["content"][0]["text"], result["isError"]

    def ok(self, name, **arguments):
        text, failed = self.call(name, **arguments)
        assert not failed, text
        return json.loads(text)

    def close(self):
        self.process.stdin.close()
        code = self.process.wait(5)
        errors = self.process.stderr.read()
        self.process.stdout.close()
        self.process.stderr.close()
        return code, errors


class Base(unittest.TestCase):
    def start(self, server_port, client_port, timeout=1.0):
        mcp = Mcp(server_port, client_port, timeout)

        def stop():
            if mcp.process.poll() is None:
                self.assertEqual((0, b""), mcp.close())
        self.addCleanup(stop)
        return mcp


class FakeBridgeTest(Base):
    def setUp(self):
        self.server, self.client = FakeBridge(), FakeBridge()
        self.addCleanup(self.server.close)
        self.addCleanup(self.client.close)
        self.mcp = self.start(self.server.port, self.client.port)

    def test_protocol(self):
        for version in ("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"):
            result = self.mcp.request("initialize", {"protocolVersion": version, "capabilities": {}, "clientInfo": {"name": "t", "version": "1"}})["result"]
            self.assertEqual(version, result["protocolVersion"])
        self.assertIn("tools", result["capabilities"])
        self.assertEqual("wkem", result["serverInfo"]["name"])
        self.assertEqual("2025-11-25", self.mcp.request("initialize", {"protocolVersion": "1999-01-01"})["result"]["protocolVersion"])
        self.mcp.notify("notifications/initialized")  # no reply, so the next one must be for the ping
        self.assertEqual({}, self.mcp.request("ping")["result"])

        tools = self.mcp.request("tools/list")["result"]["tools"]
        names = {t["name"] for t in tools}
        methods = {
            "server": "ping list_players get_player list_commands run_command get_log send_packet",
            "client": "ping get_state list_npcs get_packets send_packet inject_packet run_command read_memory get_log",
        }
        self.assertEqual({f"{side}_{m}" for side, ms in methods.items() for m in ms.split()} | {"opcodes"}, names)
        for t in tools:
            self.assertEqual("object", t["inputSchema"]["type"])
            self.assertTrue(set(t["inputSchema"]["required"]) <= set(t["inputSchema"]["properties"]))

    def test_protocol_errors(self):
        self.assertEqual(-32700, self.mcp.raw(b"{nonsense")["error"]["code"])
        self.assertEqual(-32600, self.mcp.raw(b"5")["error"]["code"])
        self.assertEqual(-32600, self.mcp.raw(b"[]")["error"]["code"])
        self.assertEqual(-32601, self.mcp.request("resources/list")["error"]["code"])
        self.assertEqual(-32602, self.mcp.request("tools/call", {"name": "nothing"})["error"]["code"])
        self.assertEqual(-32602, self.mcp.raw(b'{"jsonrpc":"2.0","id":1,"method":"ping","params":[1]}')["error"]["code"])
        batch = self.mcp.raw(b'[{"jsonrpc":"2.0","id":1,"method":"ping"},{"jsonrpc":"2.0","method":"notifications/x"},{"jsonrpc":"2.0","id":2,"method":"ping"}]')
        self.assertEqual([1, 2], [r["id"] for r in batch])

    def test_calls_reach_the_right_bridge(self):
        echo = self.mcp.ok("server_run_command", player="Boss", command="/item 70")["echo"]
        self.assertEqual(("run_command", {"player": "Boss", "command": "/item 70"}), (echo["method"], echo["params"]))
        echo = self.mcp.ok("client_read_memory", address="0x9E3060", length=4)["echo"]
        self.assertEqual(("read_memory", {"address": "0x9E3060", "length": 4}), (echo["method"], echo["params"]))
        self.assertEqual((1, 1), (len(self.server.requests), len(self.client.requests)))
        self.mcp.ok("client_get_state")
        self.assertEqual(1, len(self.client.connections), "the connection is reused")

    def test_opcodes_by_name(self):
        for opcode in (61, "61", "0x3D", "player_chat"):
            self.assertEqual(61, self.mcp.ok("client_send_packet", opcode=opcode, hex="")["echo"]["params"]["opcode"])
        self.assertIn("No opcode is called 'x'", self.mcp.call("client_send_packet", opcode="x", hex="")[0])
        self.assertEqual([{"opcode": 61, "name": "Player_Chat", "handled": "PlayerChatRequest"}], self.mcp.ok("opcodes", query="61")["opcodes"])
        self.assertGreater(len(self.mcp.ok("opcodes")["opcodes"]), 400)

    def test_bad_arguments(self):
        for name, arguments, message in (
                ("server_get_player", {}, "player is required"),
                ("server_get_player", {"player": 1.5}, "player must be string or integer"),
                ("server_get_player", {"player": True}, "player must be string or integer"),
                ("server_get_player", {"player": "a", "b": 1}, "unknown argument b"),
                ("client_get_packets", {"direction": "up"}, "direction must be one of sent, received, both"),
                ("client_get_packets", {"limit": 0}, "limit must be at least 1"),
                ("client_read_memory", {"address": 1, "length": 5000}, "length must be at most 4096")):
            self.assertEqual((message, True), self.mcp.call(name, **arguments))
        self.assertEqual([], self.server.requests + self.client.requests)

    def test_results_are_annotated(self):
        body = " ".join(["41"] * 60)
        self.client.answers["get_packets"] = {"packets": [
            {"seq": 1, "direction": "sent", "opcode": 25, "name": "", "hex": body},
            {"seq": 2, "direction": "received", "opcode": 61, "name": "", "hex": "41"},
            {"seq": 3, "direction": "received", "opcode": 73, "name": "", "hex": " ".join(["41"] * 33)}], "next": 3}
        login, chat, restart = self.mcp.ok("client_get_packets")["packets"]
        self.assertEqual("Game_Enter", login["name"])
        self.assertEqual(" ".join(["41"] * 20 + ["**"] * 32 + ["41"] * 8), login["hex"])
        self.assertEqual(("Player_Chat", "41"), (chat["name"], chat["hex"]))
        self.assertEqual(" ".join(["41"] + ["**"] * 32), restart["hex"])
        self.server.answers["get_log"] = {"lines": [{"seq": 1, "text": "No handler for packet '106'\r\n6A 00"}, {"seq": 2, "text": "x"}]}
        lines = self.mcp.ok("server_get_log")["lines"]
        self.assertEqual("Ping", lines[0]["packet"])
        self.assertNotIn("packet", lines[1])

    def test_text_encoding(self):
        self.server.answers["ping"] = {"text": "héé 게임 \u2028"}
        self.assertEqual("héé 게임 \u2028", self.mcp.ok("server_ping")["text"])
        self.client.answers["ping"] = lambda r: b'{"id":%d,"result":"\xe9"}' % r["id"]  # not UTF-8
        self.assertEqual("\ufffd", self.mcp.ok("client_ping"))

    def test_bridge_error(self):
        self.server.answers["get_player"] = lambda r: json.dumps({"id": r["id"], "error": "player 'x' is not online"}).encode()
        self.assertEqual(("server: player 'x' is not online", True), self.mcp.call("server_get_player", player="x"))

    def test_timeout_then_recovery(self):
        self.server.answers["ping"] = None
        started = time.monotonic()
        text, failed = self.mcp.call("server_ping")
        self.assertTrue(failed and "did not answer ping within 1 seconds" in text, text)
        self.assertLess(time.monotonic() - started, 3)
        self.server.answers["ping"] = {"pong": True}
        self.assertEqual({"pong": True}, self.mcp.ok("server_ping"))
        self.assertEqual(2, len(self.server.connections), "a late answer must not reach the next call")

    def test_slow_drip_times_out(self):
        def drip(request):
            for _ in range(20):
                time.sleep(0.2)
                self.server.connections[-1].sendall(b" ")
        self.server.answers["ping"] = drip
        started = time.monotonic()
        self.assertTrue(self.mcp.call("server_ping")[1])
        self.assertLess(time.monotonic() - started, 2)

    def test_lost_connection_is_not_retried(self):
        self.server.answers["run_command"] = "close"
        text, failed = self.mcp.call("server_run_command", player="a", command="item 1")
        self.assertTrue(failed and "may or may not have been carried out" in text, text)
        self.assertEqual(1, len(self.server.requests))

    def test_garbage_and_wrong_id(self):
        self.server.answers["ping"] = b"hello"
        self.assertIn("not JSON", self.mcp.call("server_ping")[0])
        self.server.answers["ping"] = b'{"id":999,"result":1}'
        self.assertIn("a different request", self.mcp.call("server_ping")[0])
        self.server.answers["ping"] = b'{"id":null,"error":"the request is too long"}'
        self.assertEqual("the request is too long", self.mcp.call("server_ping")[0])

    def test_restart_of_the_bridge(self):
        self.mcp.ok("server_ping")
        port = self.server.port
        self.server.close()
        time.sleep(0.2)
        text, failed = self.mcp.call("server_ping")
        self.assertTrue(failed and "not running" in text, text)
        self.server = FakeBridge(port)
        self.mcp.ok("server_ping")
        # restarted between two calls: the first call must work
        self.server.close()
        self.server = FakeBridge(port)
        time.sleep(0.2)
        self.mcp.ok("server_ping")


class NothingRunningTest(Base):
    def test_clear_errors(self):
        mcp = self.start(free_port(), free_port())
        text, failed = mcp.call("server_list_players")
        self.assertTrue(failed)
        self.assertIn("server bridge is not running", text)
        self.assertIn("bridge = true", text)
        self.assertIn("client bridge is not running", mcp.call("client_get_state")[0])
        self.assertEqual(501, len(mcp.ok("opcodes")["opcodes"]))


@unittest.skipUnless(os.environ.get("WKEM_REAL_SERVER_PORT"), "WKEM_REAL_SERVER_PORT is not set")
class RealServerTest(Base):
    def test_real_server(self):
        mcp = self.start(int(os.environ["WKEM_REAL_SERVER_PORT"]), free_port(), 10)
        mcp.request("initialize", {"protocolVersion": "2025-06-18"})
        self.assertTrue(mcp.ok("server_ping")["pong"])
        self.assertIn("Guest", [p["name"] for p in mcp.ok("server_list_players")["players"]])
        before = mcp.ok("server_get_player", player="Guest")
        self.assertIn("You have", mcp.ok("server_run_command", player="Guest", command="/zed 5")["output"])
        self.assertEqual(before["zed"] + 5, mcp.ok("server_get_player", player=before["id"])["zed"])
        self.assertIn("zed", [c["name"] for c in mcp.ok("server_list_commands")["commands"]])
        self.assertEqual("server: No map has the id 99999", mcp.call("server_run_command", player="Guest", command="map 99999")[0])
        since = mcp.ok("server_get_log")["next"]
        self.assertEqual({"sent": 5}, mcp.ok("server_send_packet", player="Guest", opcode="Dev_Command", hex="02 05 00 00 00"))
        lines = mcp.ok("server_get_log", since=since)["lines"]
        self.assertTrue(any("bridge sent opcode 94" in x["text"] for x in lines), lines)


if __name__ == "__main__":
    unittest.main()
