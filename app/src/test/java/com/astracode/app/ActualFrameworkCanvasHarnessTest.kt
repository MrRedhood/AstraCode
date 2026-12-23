package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ActualFrameworkCanvasHarnessTest{
    private fun execute(script:String,dir:File,seconds:Long=600):String{
        val proc=ProcessBuilder("bash","-c",script).directory(dir).redirectErrorStream(true).start()
        val reader=Executors.newSingleThreadExecutor()
        try{
            val future=reader.submit(java.util.concurrent.Callable{proc.inputStream.bufferedReader().readText()})
            assertTrue("Framework process timed out: "+script.take(120),proc.waitFor(seconds,TimeUnit.SECONDS))
            val log=future.get(10,TimeUnit.SECONDS);assertEquals(log.takeLast(10000),0,proc.exitValue());return log
        }finally{proc.destroyForcibly();reader.shutdownNow()}
    }
    private fun fixture(kind:CanvasFramework)=generateCanvas(CanvasDraft(kind,"com.astra.canvas",listOf(
        CanvasItem(1,CanvasKind.TITLE,"Canvas fixture"),CanvasItem(2,CanvasKind.BUTTON,"Run fixture"),CanvasItem(3,CanvasKind.INPUT,"Input fixture"),
        CanvasItem(4,CanvasKind.CHECK,"Check fixture"),CanvasItem(5,CanvasKind.SWITCH,"Switch fixture"))))
    private fun enabled(){assumeTrue("Dedicated Testing Systems framework job runs actual compiler fixtures",System.getenv("ASTRA_RUN_FRAMEWORK_FIXTURES")=="true")}
    @Test fun actualReactCompilerAndBrowserRunGeneratedComponent(){
        enabled()
        val project=File(requireNotNull(System.getenv("ASTRA_FRAMEWORK_PROJECT"))).canonicalFile
        val temp=Files.createTempDirectory("astra-react-actual").toFile().canonicalFile
        try{
            val source=fixture(CanvasFramework.REACT)
            val output=writeFrameworkCanvasHarness(CanvasFramework.REACT,source,temp,project)
            execute(canvasHarnessScript(CanvasFramework.REACT,temp,project),temp)
            assertNotNull(resolveCanvasPreviewFile(output,"/bundle.js"))
            // Fixture-only action after the actual React bundle loads. The production source remains exact.
            File(output,"index.html").appendText("""<script>const timer=setInterval(()=>{const b=[...document.querySelectorAll('button')].find(x=>x.textContent==='Run fixture');if(b){clearInterval(timer);b.click()}},50)</script>""")
            val dom=execute("google-chrome --headless --no-sandbox --disable-gpu --disable-dev-shm-usage --disable-background-networking --dump-dom --virtual-time-budget=8000 "+shellQuote(File(output,"index.html").toURI().toString()),temp,60)
            assertTrue(dom,dom.contains("Canvas fixture") && dom.contains("Input fixture") && dom.contains("Check fixture") && dom.contains("Switch fixture"))
            assertTrue(dom,dom.contains("Preview action 2"))
        }finally{eraseCanvasPreview(temp)}
    }
    @Test fun actualFlutterCompilerAndWidgetTestRunGeneratedComponent(){
        enabled()
        val temp=Files.createTempDirectory("astra-flutter-actual").toFile().canonicalFile
        try{
            val source=fixture(CanvasFramework.FLUTTER)
            val output=writeFrameworkCanvasHarness(CanvasFramework.FLUTTER,source,temp,temp)
            execute(canvasHarnessScript(CanvasFramework.FLUTTER,temp,temp),temp)
            assertNotNull(resolveCanvasPreviewFile(output,"/index.html"))
            assertNotNull(resolveCanvasPreviewFile(output,"/main.dart.js"))
            val app=File(temp,"astra_preview")
            File(app,"test").mkdirs()
            File(app,"test/canvas_fixture_test.dart").writeText("""import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import '../lib/astra_canvas_screen.dart';
void main() {
  testWidgets('generated widgets render and invoke action', (tester) async {
    int action = 0;
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: AstraCanvasScreen(onAction: (id) => action = id))));
    expect(find.text('Canvas fixture'), findsOneWidget);
    expect(find.text('Input fixture'), findsOneWidget);
    await tester.tap(find.text('Run fixture'));
    await tester.pump();
    expect(action, 2);
    await tester.tap(find.text('Check fixture'));
    await tester.pump();
    expect(tester.widget<CheckboxListTile>(find.byType(CheckboxListTile)).value, true);
    await tester.tap(find.text('Switch fixture'));
    await tester.pump();
    expect(tester.widget<SwitchListTile>(find.byType(SwitchListTile)).value, true);
  });
}
""")
            val log=execute("flutter test --no-pub test/canvas_fixture_test.dart",app,180)
            assertTrue(log,log.contains("All tests passed"))
        }finally{eraseCanvasPreview(temp)}
    }
}
