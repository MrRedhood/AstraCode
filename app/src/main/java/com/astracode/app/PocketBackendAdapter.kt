package com.astracode.app

internal data class PocketBackendPlan(val kind:PocketRuntimeKind,val path:String,val port:Int,val token:String){
    init{
        require(port in 1024..65535 && token.matches(Regex("[a-f0-9]{48}")))
        val suffix=if(kind==PocketRuntimeKind.NODE)"(?:js|mjs|cjs)" else  "py"
        require(path.length in 1..160 && path.matches(Regex("[A-Za-z0-9_/-]+\\."+suffix)) && !path.startsWith("/") && path.split('/').none{it.isBlank()||it.startsWith('.')})
    }
    val prefix get()="/session/"+token
    val endpoint get()="http://127.0.0.1:"+port+prefix+"/"
    val healthPath get()=prefix+"/__astra_local_health"
    val runtime get()=if(kind==PocketRuntimeKind.NODE)"node" else "python"
}
internal fun pocketBackendAdapter(kind:PocketRuntimeKind):String=when(kind){
    PocketRuntimeKind.NODE->"""
        import http from 'node:http';
        import {pathToFileURL} from 'node:url';
        import {resolve} from 'node:path';
        import {timingSafeEqual} from 'node:crypto';
        const entry=process.argv[2], port=Number(process.argv[3]), token=process.argv[4];
        if (!Number.isInteger(port)||port<1024||port>65535||!(/^[a-f0-9]{48}$/).test(token)) process.exit(2);
        const prefix='/session/'+token;
        const module=await import(pathToFileURL(resolve(entry)).href);
        const handler=typeof module.default==='function'?module.default:typeof module.handler==='function'?module.handler:module.default?.handler;
        if(typeof handler!=='function')throw Error('Export an HTTP request handler or compatible Express application.');
        function send(res,status,data){
          const body=JSON.stringify(data);
          res.writeHead(status,{'Content-Type':'application/json','Content-Length':Buffer.byteLength(body),'Connection':'close','Cache-Control':'no-store','Referrer-Policy':'no-referrer'});
          res.end(body);
        }
        const server=http.createServer((req,res)=>{
          const original=req.url||'';
          const candidate=original.split('/')[2]||'';
          const expectedHost='127.0.0.1:'+port;
          if(req.headers.host!==expectedHost||candidate.length!==token.length||!(/^[a-f0-9]{48}$/).test(candidate)||!timingSafeEqual(Buffer.from(candidate),Buffer.from(token))||!original.startsWith(prefix+'/')){
            send(res,403,{error:'private session'});return;
          }
          if(req.headers.origin && req.headers.origin!=='http://'+expectedHost){send(res,403,{error:'origin refused'});return;}
          req.url=original.slice(prefix.length);
          if(req.url==='/__astra_local_health'&&req.method==='GET'){send(res,200,{ok:true,runtime:'node'});return;}
          try{
            const result=handler(req,res);
            if(result&&typeof result.then==='function')result.catch(()=>{if(!res.headersSent)send(res,500,{error:'backend failure'});else res.destroy();});
          }catch(_){if(!res.headersSent)send(res,500,{error:'backend failure'});else res.destroy();}
        });
        server.requestTimeout=5000;
        server.headersTimeout=3000;
        server.listen(port,'127.0.0.1');
        setTimeout(()=>server.close(()=>process.exit(0)),300000).unref();
    """.trimIndent()+"\n"
    PocketRuntimeKind.PYTHON->"""
        import hmac
        import importlib.util
        import json
        import os
        import re
        import sys
        import time
        from wsgiref.simple_server import make_server, WSGIRequestHandler
        entry, port_text, token = sys.argv[1:4]
        port=int(port_text)
        if not (1024 <= port <= 65535 and re.fullmatch('[a-f0-9]{48}', token)):
            raise SystemExit(2)
        entry=os.path.abspath(entry)
        sys.path.insert(0, os.path.dirname(entry))
        spec=importlib.util.spec_from_file_location('astra_local_user_app', entry)
        app_module=importlib.util.module_from_spec(spec)
        sys.modules[spec.name]=app_module
        spec.loader.exec_module(app_module)
        app=app_module.app
        if not callable(app):
            raise TypeError('Expected a WSGI app callable.')
        prefix='/session/'+token
        def response(start,status,data):
            body=json.dumps(data).encode()
            start(status,[('Content-Type','application/json'),('Content-Length',str(len(body))),('Cache-Control','no-store'),('Referrer-Policy','no-referrer')])
            return [body]
        def dispatch(env,start):
            path=env.get('PATH_INFO','')
            host='127.0.0.1:'+str(port)
            pieces=path.split('/')
            candidate=pieces[2] if len(pieces)>2 else ''
            if env.get('HTTP_HOST')!=host or not re.fullmatch('[a-f0-9]{48}',candidate) or not hmac.compare_digest(candidate,token) or not path.startswith(prefix+'/'):
                return response(start,'403 Forbidden',{'error':'private session'})
            if env.get('HTTP_ORIGIN') not in (None,'http://'+host):
                return response(start,'403 Forbidden',{'error':'origin refused'})
            env['PATH_INFO']=path[len(prefix):]
            env['SCRIPT_NAME']=prefix
            if env['PATH_INFO']=='/__astra_local_health' and env.get('REQUEST_METHOD')=='GET':
                return response(start,'200 OK',{'ok':True,'runtime':'python'})
            return app(env,start)
        class Quiet(WSGIRequestHandler):
            def setup(self):
                self.request.settimeout(5)
                super().setup()
            def log_message(self, fmt, *args):
                pass
        with make_server('127.0.0.1',port,dispatch,handler_class=Quiet) as server:
            server.timeout=1
            deadline=time.monotonic()+300
            while time.monotonic()<deadline:
                server.handle_request()
    """.trimIndent()+"\n"
}
internal fun pocketBackendCommand(plan:PocketBackendPlan):String{
    val executable=plan.kind.executable
    val mode=if(plan.kind==PocketRuntimeKind.NODE)" --input-type=module -" else  " -"
    return "set -e\ncommand -v timeout >/dev/null\ncommand -v "+executable+" >/dev/null\nexec timeout 300 "+executable+mode+" './"+plan.path+"' "+plan.port+" '"+plan.token+"' <<'ASTRA_POCKET_ADAPTER'\n"+pocketBackendAdapter(plan.kind)+"ASTRA_POCKET_ADAPTER\n"
}
