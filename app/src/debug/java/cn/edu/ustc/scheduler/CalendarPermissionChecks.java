package cn.edu.ustc.scheduler;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.CalendarContract;
import java.util.UUID;

/** Host orchestration revokes/restores the real runtime permissions between phases. */
final class CalendarPermissionChecks {
    static String run(Context context, TaskStore store, Bundle args) {
        String phase=args.getString("phase", "");
        String deleted=id(args.getString("delete_id"));
        String deferred=id(args.getString("deferred_id"));
        check(!deleted.equals(deferred),"独立测试ID");
        if(phase.equals("calendar_permissions_seed")) {
            check(CalendarBridge.hasPermission(context),"开始前已有日历读写权限");
            check(store.get(deleted)==null&&store.get(deferred)==null,"测试ID未使用");
            Task task=task(deleted);store.save(task);
            check(task.calendarEventId>0,"撤权前写入真实事件");
            return "PASS: calendar_permissions_seed "+task.calendarEventId+"\n";
        }
        long event=Long.parseLong(args.getString("event_id","-1"));
        check(event>0,"合法测试事件ID");
        if(phase.equals("calendar_permissions_denied")) {
            check(!CalendarBridge.hasPermission(context),"日历权限已真实撤销");
            Task original=owned(store,deleted);check(original.calendarEventId==event,"匹配测试事件");
            store.delete(deleted);
            check(store.get(deleted)==null,"无权限时本地删除仍成功");
            check(queued(store,event),"无权限时保留对应日历删除补偿");
            check(store.get(deferred)==null,"延后同步ID未使用");
            Task later=task(deferred);store.save(later);
            check(owned(store,deferred).calendarEventId<0,"无权限时任务本地保存且未伪报日历同步");
        } else if(phase.equals("calendar_permissions_restored")) {
            check(CalendarBridge.hasPermission(context),"日历权限已恢复");
            check(queued(store,event),"删除补偿仍待执行");
            try(Cursor cursor=context.getContentResolver().query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,event),new String[]{"title","deleted"},null,null,null)) {
                check(cursor!=null&&cursor.moveToFirst()&&cursor.getString(0).equals(title(deleted))&&cursor.getInt(1)==0,"撤权期间测试日历事件仍在");
            }
            owned(store,deferred);store.refreshIntegrations();
            check(!queued(store,event),"恢复后对应补偿已清理");
            try(Cursor cursor=context.getContentResolver().query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,event),new String[]{"deleted"},null,null,null)) {
                check(cursor==null||!cursor.moveToFirst()||cursor.getInt(0)==1,"恢复后遗留事件已移除");
            }
            Task saved=owned(store,deferred);check(saved.calendarEventId>0,"撤权期间保存的任务已补同步");
            try(Cursor cursor=context.getContentResolver().query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,saved.calendarEventId),new String[]{"title","dtstart","deleted"},null,null,null)) {
                check(cursor!=null&&cursor.moveToFirst()&&cursor.getString(0).equals(title(deferred))&&cursor.getLong(1)==saved.dueAt&&cursor.getInt(2)==0,"补同步事件标题时间一致");
            }
        } else if(phase.equals("calendar_permissions_cleanup")) {
            check(CalendarBridge.hasPermission(context),"清理前权限已恢复");
            for(String taskId:new String[]{deleted,deferred})if(store.get(taskId)!=null){owned(store,taskId);store.delete(taskId,false);}
            store.refreshIntegrations();
            check(!queued(store,event),"本轮补偿已清理");
        } else throw new IllegalArgumentException("Unknown calendar permission phase");
        return "PASS: "+phase+"\n";
    }
    private static boolean queued(TaskStore store,long event) {
        try(Cursor cursor=store.getReadableDatabase().query("pending_calendar_deletes",new String[]{"event_id"},"event_id=?",new String[]{Long.toString(event)},null,null,null)) {
            return cursor.moveToFirst();
        }
    }
    private static Task task(String id) {Task task=new Task();task.id=id;task.source="自动测试";task.title=title(id);task.dueAt=System.currentTimeMillis()+3600000;return task;}
    private static String title(String id){return "自动测试 · 日历权限 "+id;}
    private static Task owned(TaskStore store,String id) {Task task=store.get(id);check(task!=null&&"自动测试".equals(task.source)&&title(id).equals(task.title),"只操作本轮合成任务");return task;}
    private static String id(String input){String canonical=UUID.fromString(input).toString();check(canonical.equals(input),"规范测试UUID");return canonical;}
    private static void check(boolean passed,String label){if(!passed)throw new AssertionError(label);}
}
