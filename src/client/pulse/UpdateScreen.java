package pulse;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.chat.Component;

final class UpdateScreen extends Screen {
    private final List<AfterExit.Change> items;
    private int page,rows,left,top,w,h;
    private Button previous,next;
    private static final int GREEN=0xFF79EAC5, WHITE=0xFFF4FAFF, MUTED=0xFFBFD1E6;
    UpdateScreen(List<AfterExit.Change> list) {
        super(Component.literal("模组下载完成"));
        items=list;
    }
    @Override protected void init() {
        rows=Math.min(items.size(),Math.max(1,Math.min(6,(height-158)/16)));
        page=Math.min(page,(items.size()-1)/rows);
        w=Math.min(width-16,340);
        h=132+rows*16;
        left=(width-w)/2;
        top=(height-h)/2;
        int bottom=top+h-32;
        int bw=(w-34)/2;
        addRenderableWidget(Button.builder(Component.literal("退出游戏并安装"),b->minecraft.stop())
                .bounds(left+14,bottom,bw,20).build());
        addRenderableWidget(Button.builder(Component.literal("稍后退出"),b->onClose())
                .bounds(left+20+bw,bottom,bw,20).build());
        if(items.size()>rows){
            previous=addRenderableWidget(Button.builder(Component.literal("<"),b->{page--;controls();})
                    .bounds(left+w-68,top+28,23,16).build());
            next=addRenderableWidget(Button.builder(Component.literal(">"),b->{page++;controls();})
                    .bounds(left+w-39,top+28,23,16).build());
            controls();
        }
    }
    private void controls(){previous.active=page>0;next.active=(page+1)*rows<items.size();}
    @Override public void onClose(){minecraft.setScreen(new TitleScreen());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mouseX,int mouseY,float delta) {
        int x=left,y=top;
        g.fill(x+3,y+4,x+w+3,y+h+4,0x68000000);
        g.fill(x,y,x+w,y+h,0xF4111E2D);
        g.fill(x,y,x+w,y+21,0xFF1C3448);
        g.fill(x,y,x+3,y+21,GREEN);
        g.text(font,"PULSEPATCH",x+14,y+7,GREEN,false);
        String proof="加密传输   /   已验签";
        g.text(font,proof,x+w-14-font.width(proof),y+7,GREEN,false);
        String pages=items.size()>rows?"    "+(page+1)+" / "+((items.size()+rows-1)/rows):"";
        g.text(font,"已下载 "+items.size()+" 个模组"+pages,x+14,y+32,WHITE,false);
        for(int i=0;i<rows;i++) {
            int at=page*rows+i;
            if(at>=items.size())break;
            var c=items.get(at);
            int line=y+48+i*16;
            g.fill(x+12,line,x+w-12,line+15,0x602A4359);
            String action=c.oldName().isEmpty()?"新增":"更新";
            String versions=c.oldVersion().isEmpty()?c.item().version():c.oldVersion()+" → "+c.item().version();
            versions=font.plainSubstrByWidth(versions,(w-55)/2);
            g.text(font,action,x+18,line+4,GREEN,false);
            g.text(font,font.plainSubstrByWidth(c.item().id(),w-font.width(versions)-70),x+44,line+4,WHITE,false);
            g.text(font,versions,x+w-19-font.width(versions),line+4,MUTED,false);
        }
        g.text(font,"退出后自动安装，校验成功后删除同 ID 旧版。",x+14,y+h-73,WHITE,false);
        g.text(font,"安装完成后，重新启动游戏即可进服。",x+14,y+h-57,MUTED,false);
        super.extractRenderState(g,mouseX,mouseY,delta);
    }
}
