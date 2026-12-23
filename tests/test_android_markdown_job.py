"""Run MarkdownJob's worker against deterministic Android scheduler and file-queue doubles."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


JAVA = Path(__file__).resolve().parents[1] / "android/app/src/main/java/com/arbi11/quib27"
PROBE = r"""
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.*;

class Probe {
    static final QuibApp app=new QuibApp();
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    static void drain(){
        int limit=30;
        while(!app.files.isEmpty()){require(--limit>0);app.files.remove().run();}
    }
    public static void main(String[] args){
        MarkdownJob worker=new MarkdownJob();
        JobParameters p=new JobParameters();
        MarkdownJob.schedule(app);
        drain();
        require(app.jobs.queue.isEmpty());
        app.store.pending=3;
        MarkdownJob.schedule(app);
        MarkdownJob.schedule(app);
        drain();
        require(app.jobs.queue.size()==1);
        require(worker.onStartJob(p));
        require(app.store.pending==3); // Never convert on the start callback.
        app.files.execute(()->require(app.store.pending==2)); // Foreground work gets a turn.
        drain();
        require(app.store.pending==0&&app.jobs.queue.isEmpty()&&p.closed);

        app.store.pending=1;
        MarkdownJob.schedule(app);drain();
        worker.onStartJob(new JobParameters());
        ListeningService.active=true;drain();
        require(worker.retries==1&&app.store.pending==1);
        ListeningService.active=false;
        app.store.failing=true;
        worker.onStartJob(new JobParameters());drain();
        require(worker.retries==2&&app.store.pending==1);
        app.store.failing=false;
        JobParameters stopped=new JobParameters();
        worker.onStartJob(stopped);
        require(worker.onStopJob(stopped));
        drain();
        require(app.store.pending==1&&worker.retries==2);
        JobParameters interrupted=new JobParameters();
        app.store.duringWork=()->require(worker.onStopJob(interrupted));
        worker.onStartJob(interrupted);drain();
        require(app.store.canceled&&app.store.pending==1&&worker.retries==2);

        // An import during the last acknowledgement must leave work for the next dequeue.
        JobParameters finishing=new JobParameters();
        finishing.afterComplete=()->{app.store.pending++;MarkdownJob.schedule(app);};
        worker.onStartJob(finishing);drain();
        require(finishing.closed&&app.store.pending==0&&app.jobs.queue.isEmpty());

        app.jobs.reject=true;app.store.pending=2;
        MarkdownJob.schedule(app);drain();
        require(app.store.pending==0);
    }
}
class Context { Context getApplicationContext(){return this;} }
class QuibApp extends Context {
    final Files files=new Files();
    final JobScheduler jobs=new JobScheduler();
    final Store store=new Store();
    final AtomicReference<String> enhancing=new AtomicReference<>("");
    JobScheduler getSystemService(Class<?> cls){return jobs;}
}
class Files extends ArrayDeque<Runnable> { void execute(Runnable r){add(r);} }
class Store { int pending; boolean failing,canceled; Runnable duringWork; }
class MarkdownMigration {
    static boolean hasPending(Store s){return s.pending>0;}
    static boolean runNext(Store s)throws Exception{
        if(s.failing)throw new Exception();
        if(s.pending==0)return false;
        if(s.duringWork!=null){
            s.duringWork.run();s.duringWork=null;
            if(Thread.interrupted()){s.canceled=true;throw new InterruptedException();}
        }
        s.pending--;return true;
    }
}
class ListeningService {static boolean active; static boolean busy(){return active;}}
class SystemClock {static long elapsedRealtime(){return 1;}}
record ComponentName(Context app,Class<?> cls) {}
class JobInfo {
    static final int BACKOFF_POLICY_EXPONENTIAL=1;
    static class Builder {
        Builder(int id,ComponentName name){}
        Builder setPersisted(boolean flag){Probe.require(flag);return this;}
        Builder setRequiresStorageNotLow(boolean flag){Probe.require(flag);return this;}
        Builder setRequiresBatteryNotLow(boolean flag){return this;}
        Builder setBackoffCriteria(long ms,int type){Probe.require(ms>0);return this;}
        JobInfo build(){return new JobInfo();}
    }
}
class JobWorkItem {static class Builder {JobWorkItem build(){return new JobWorkItem();}}}
class JobScheduler {
    static final int RESULT_SUCCESS=1;
    boolean reject;
    final Queue<JobWorkItem> queue=new ArrayDeque<>();
    int enqueue(JobInfo info,JobWorkItem item){if(reject)return 0;queue.add(item);return RESULT_SUCCESS;}
}
class JobParameters {
    static final int STOP_REASON_CANCELLED_BY_APP=1;
    boolean closed;
    Runnable afterComplete;
    int getStopReason(){return 0;}
    JobWorkItem dequeueWork(){
        JobWorkItem item=Probe.app.jobs.queue.peek();
        closed=item==null;
        return item;
    }
    void completeWork(JobWorkItem item){
        Probe.require(Probe.app.jobs.queue.remove()==item);
        if(afterComplete!=null){afterComplete.run();afterComplete=null;}
    }
}
abstract class JobService {
    int retries;
    Object getApplication(){return Probe.app;}
    void jobFinished(JobParameters p,boolean retry){Probe.require(retry&&!p.closed);retries++;}
    abstract boolean onStartJob(JobParameters p);
    abstract boolean onStopJob(JobParameters p);
}
"""


@unittest.skipUnless(shutil.which("java"), "Requires a Java 17+ source launcher")
class AndroidMarkdownJobTest(unittest.TestCase):
    def test_worker_yields_resumes_and_handles_late_work(self):
        source = (JAVA / "MarkdownJob.java").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as directory:
            probe = Path(directory) / "Probe.java"
            probe.write_text(PROBE + source[source.index("final class MarkdownJob"):], encoding="utf-8")
            subprocess.run(["java", str(probe)], check=True, timeout=45)
