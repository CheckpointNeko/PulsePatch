import java.nio.file.*;
import java.util.*;
import javax.tools.ToolProvider;

/** Generate minimal, isolated game doubles for Probe. Nothing under checks/ is packaged. */
class ScreenFixtures {
    static Path out;
    static List<String> options;
    static void source(String name,String body)throws Exception{
        int dot=name.lastIndexOf('.');
        Path p=out.resolve(name.replace('.','/')+".java");
        Files.createDirectories(p.getParent());
        Files.writeString(p,"package "+name.substring(0,dot)+";\npublic "+body);
        options.add(p.toString());
    }
    public static void main(String[] args)throws Exception{
        out=Path.of(args[0]);
        boolean old=args[1].equals("intermediary"),forge=args[1].equals("srg"),gui=args[1].equals("gui");
        options=new ArrayList<>(List.of("--release","8","-Xlint:-options","-proc:none","-encoding","UTF-8","-d",out.toString()));
        String mc=old?"net.minecraft.":"net.minecraft.client.";
        String screens=old?mc:mc+"gui.screens.";
        String text=old?"net.minecraft.class_2561":"net.minecraft.network.chat.Component";
        String base=old?"class_437":"Screen",dialog=old?"class_410":"ConfirmScreen",client=old?"class_310":"Minecraft";
        String field=old?"field_1755":forge?"f_91080_":"screen";
        String setter=old?"method_1507":forge?"m_91152_":"setScreen";
        String getter=old?"method_1551":forge?"m_91087_":"getInstance";
        source("it.unimi.dsi.fastutil.booleans.BooleanConsumer","interface BooleanConsumer {void accept(boolean yes);}");
        if(old){
            source(text,"interface class_2561 {}");
            source(mc+"class_2585","class class_2585 implements class_2561 {String s;public class_2585(String s){this.s=s;}public String toString(){return s;}}");
        }else source(text,"class Component {String s; public static Component "+(forge?"m_237113_":"literal")+
                "(String s){Component t=new Component();t.s=s;return t;} public String toString(){return s;}}");
        source(screens+base,"class "+base+" {}");
        source(screens+(old?"class_419":"DisconnectedScreen"),"class "+(old?"class_419":"DisconnectedScreen")+" extends "+base+" {}");
        String label=old?"String":text;
        source(screens+dialog,"""
            class %1$s extends %2$s {
                public final it.unimi.dsi.fastutil.booleans.BooleanConsumer callback;
                public final String title,body;
                public %1$s(it.unimi.dsi.fastutil.booleans.BooleanConsumer c,%3$s t,%3$s b,%4$s yes,%4$s no){
                    callback=c;title=t.toString();body=b.toString();
                    if(!title.startsWith("PulsePatch")||!body.startsWith("127.0.0.1:25565")||
                            !no.toString().equals("拒绝"))throw new AssertionError("unexpected dialog");
                }
            }
            """.formatted(dialog,base,text,label));
        String host="""
            public %1$s %2$s;
            public void %3$s(%1$s next){%2$s=next;}
            public void step() {
                if(!(%2$s instanceof %4$s))return;
                %4$s page=(%4$s)%2$s;
                if(!"approve".equals(System.getProperty("fixture.answer"))){
                    System.out.println("FIXTURE REJECT");page.callback.accept(false);return;
                }
                if(page.title.contains("仅允许")){
                    if(!page.body.contains("病毒"))throw new AssertionError("warning missing");
                    try{Thread.sleep(900);}catch(Exception e){throw new AssertionError(e);}
                }
                page.callback.accept(true);
            }
            """.formatted(screens+base,field,setter,screens+dialog);
        if(gui)source(mc+"Gui","class Gui {"+host+"public "+screens+base+" screen(){return screen;} }");
        source(mc+client,"""
            class %1$s implements java.util.concurrent.Executor {
                static %1$s mock=new %1$s();
                public static %1$s %2$s(){return mock;}
                %3$s
                public void execute(Runnable r){r.run();%4$sstep();}
            }
            """.formatted(client,getter,gui?"public final Gui gui=new Gui();":host,gui?"gui.":""));
        if(ToolProvider.getSystemJavaCompiler().run(null,null,null,options.toArray(String[]::new))!=0)throw new Exception("Mock compile");
    }
}
