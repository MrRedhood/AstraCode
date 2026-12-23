package com.astracode.app

internal fun missionRunnableTestPath(spec:MissionSpec,path:String):Boolean=when(spec.target){
    GoalTarget.APK,GoalTarget.BUNDLE->path.startsWith(spec.module+"/src/test/") && (path.endsWith(".kt") || path.endsWith(".java"))
    GoalTarget.NODE->contextTestPath(path) && path.substringAfterLast('.') in setOf("js","mjs","cjs","ts","tsx","jsx")
    GoalTarget.PYTHON->contextTestPath(path) && path.endsWith(".py")
    GoalTarget.CUSTOM->false
}
internal fun missionProductionPath(spec:MissionSpec,path:String):Boolean=when(spec.target){
    GoalTarget.APK,GoalTarget.BUNDLE->path.startsWith(spec.module+"/src/main/") && (path.endsWith(".kt") || path.endsWith(".java"))
    GoalTarget.NODE->!contextTestPath(path) && path.substringAfterLast('.') in setOf("js","mjs","cjs","ts","tsx","jsx")
    GoalTarget.PYTHON->!contextTestPath(path) && path.endsWith(".py")
    GoalTarget.CUSTOM->false
}
internal fun missionMissingTestPlan(spec:MissionSpec,assignments:List<Assignment>):Boolean{
    val paths=assignments.flatMap{it.paths}
    return paths.any{missionProductionPath(spec,it)} && paths.none{missionRunnableTestPath(spec,it)}
}
internal fun missionMissingTestChanges(spec:MissionSpec,changes:List<Revision>):Boolean=
    changes.any{it.before!=it.after && missionProductionPath(spec,it.path)} &&
        changes.none{it.before!=it.after && it.after!=null && missionRunnableTestPath(spec,it.path)}
internal fun missionTestPlanHint(spec:MissionSpec):String=when(spec.target){
    GoalTarget.APK,GoalTarget.BUNDLE->"Include meaningful runnable JVM regression test changes under "+spec.module+"/src/test/ and necessary test dependencies. A UI-only test does not satisfy the configured JVM test task."
    GoalTarget.NODE->"Include regression test files discovered by the configured npm test command, plus necessary non-destructive runner configuration if required."
    GoalTarget.PYTHON->"Include unittest-discoverable regression test source with meaningful assertions and necessary package init files."
    GoalTarget.CUSTOM->""
}
