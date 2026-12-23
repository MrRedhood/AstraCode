package com.astracode.app

import android.database.sqlite.SQLiteDatabase
import android.content.ContentValues
import org.json.JSONObject
import org.json.JSONArray
import java.io.Closeable

/** New isolated in-memory SQLite fixture service; never opens a selected or production database. */
internal class PocketSqliteStore:Closeable{
    private val db=SQLiteDatabase.create(null)
    init{db.execSQL("CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT NOT NULL)")}
    @Synchronized fun respond(request:PocketRequest):PocketReply{
        if(request.path=="/rows"){
            return when(request.method){
                "GET","HEAD"->{
                    val rows=JSONArray()
                    db.rawQuery("SELECT id,label FROM items ORDER BY id LIMIT 100",null).use{c->
                        while(c.moveToNext())rows.put(JSONObject().put("id",c.getLong(0)).put("label",c.getString(1)))
                    }
                    pocketText(200,rows.toString(),"application/json; charset=utf-8")
                }
                "POST"->{
                    if(request.body.size>4096)return pocketText(413,"Fixture row exceeds limit.")
                    val value=ContractJson(request.body.toString(Charsets.UTF_8)).parse()
                    require(value is Map<*,*> && value.keys==setOf("label"))
                    val label=value["label"] as? String ?:error("Expected label string.")
                    require(label.length in 1..300 && label.none(Char::isISOControl))
                    val count=db.rawQuery("SELECT count(*) FROM items",null).use{c->check(c.moveToFirst());c.getInt(0)}
                    if(count>=100)return pocketText(413,"Fixture table is full.")
                    val id=db.insertOrThrow("items",null,ContentValues().apply{put("label",label)})
                    pocketText(201,JSONObject().put("id",id).toString(),"application/json; charset=utf-8")
                }
                else->pocketText(405,"Use GET or POST /rows.")
            }
        }
        val match=Regex("/rows/([1-9][0-9]{0,9})").matchEntire(request.path)
        if(match!=null&&request.method=="DELETE"){
            val count=db.delete("items","id=?",arrayOf(match.groupValues[1]))
            return pocketText(if(count==1)204 else 404,"")
        }
        return pocketText(404,"Unknown fixture route.")
    }
    @Synchronized override fun close(){db.close()}
}

internal enum class PocketRuntimeKind(val suffix:String,val executable:String){
    NODE("js","node"), PYTHON("py","python3")
}
internal fun pocketRuntimeStarter(kind:PocketRuntimeKind):String=when(kind){
    PocketRuntimeKind.NODE->"""
        'use strict';
        import('node:http').then(({default: http}) => {
        const port = Number(process.argv[2]);
        if (!Number.isInteger(port) || port < 1024 || port > 65535) process.exit(2);
        const server = http.createServer((req, res) => {
          const ok = req.method === 'GET' && req.url === '/health';
          const body = JSON.stringify(ok ? {ok:true,runtime:'node'} : {error:'not found'});
          res.writeHead(ok ? 200 : 404, {'Content-Type':'application/json','Content-Length':Buffer.byteLength(body),'Connection':'close'});
          res.end(body);
        });
        server.requestTimeout = 3000;
        server.headersTimeout = 3000;
        server.maxRequestsPerSocket = 1;
        server.listen(port, '127.0.0.1');
        setTimeout(() => server.close(() => process.exit(0)), 300000).unref();
        });
    """.trimIndent()+"\n"
    PocketRuntimeKind.PYTHON->"""
        import json
        import sys
        import time
        from http.server import HTTPServer, BaseHTTPRequestHandler

        port = int(sys.argv[1])
        if not 1024 <= port <= 65535:
            raise SystemExit(2)
        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                ok = self.path == '/health'
                body = json.dumps({'ok': True, 'runtime': 'python'} if ok else {'error': 'not found'}).encode()
                self.send_response(200 if ok else 404)
                self.send_header('Content-Type', 'application/json')
                self.send_header('Content-Length', str(len(body)))
                self.send_header('Connection', 'close')
                self.end_headers()
                self.wfile.write(body)
            def log_message(self, fmt, *args):
                pass
        with HTTPServer(('127.0.0.1', port), Handler) as server:
            server.timeout = 1
            deadline = time.monotonic() + 300
            while time.monotonic() < deadline:
                server.handle_request()
    """.trimIndent()+"\n"
}
internal fun pocketRuntimeCommand(kind:PocketRuntimeKind,path:String,port:Int):String{
    require(path.length in 1..160 && path.matches(Regex("[A-Za-z0-9_/-]+\\."+kind.suffix)) && !path.startsWith("/") && path.split('/').none{it.isBlank()||it.startsWith('.')})
    require(port in 1024..65535)
    return "set -e\ncommand -v timeout >/dev/null\ncommand -v "+kind.executable+" >/dev/null\nexec timeout 300 "+kind.executable+" './"+path+"' "+port+"\n"
}
