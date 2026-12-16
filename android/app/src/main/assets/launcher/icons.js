function makeIcons(T){
var U=0;function u(){return 'k'+(++U)}
var FONT='font-family="Roboto,Arial,Helvetica,sans-serif"';
function sv(vb,w,h,inner){return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="'+vb+'" width="'+w+'" height="'+h+'" style="display:block;overflow:visible">'+inner+'</svg>'}
function sheen(g,op){return op?'<linearGradient id="'+g+'" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff" stop-opacity="'+op+'"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></linearGradient>':''}
function shape(kind,geo,pl,cx,cy){var s='',el=kind==='c'?'circle':'path';
 var at=kind==='c'?'cx="'+geo[0]+'" cy="'+geo[1]+'" r="'+geo[2]+'"':'d="'+geo+'"';
 if(pl.shadow)s+='<'+el+' '+at+' fill="rgba(0,0,0,.4)" transform="translate(0 4)"/>';
 if(pl.glow)s+='<'+el+' '+at+' fill="none" stroke="'+pl.glow+'" stroke-width="'+(pl.sw*2.6)+'" opacity=".75" filter="url(#'+pl.blur+')"/>';
 s+='<'+el+' '+at+' fill="'+pl.fill+'" stroke="'+pl.stroke+'" stroke-width="'+pl.sw+'" stroke-linejoin="round"/>';
 if(pl.dash){ if(kind==='c')s+='<circle cx="'+geo[0]+'" cy="'+geo[1]+'" r="'+(geo[2]-6)+'" fill="none" stroke="'+pl.dash+'" stroke-width="1.8" stroke-dasharray="5 4"/>';
  else s+='<path d="'+geo+'" fill="none" stroke="'+pl.dash+'" stroke-width="1.8" stroke-dasharray="5 4" transform="translate('+cx+' '+cy+') scale(.92) translate('+(-cx)+' '+(-cy)+')"/>'}
 return s}
function txt(x,y,size,str,pl,fill){return '<text x="'+x+'" y="'+y+'" text-anchor="middle" '+FONT+' font-weight="'+(pl.fw||800)+'" font-size="'+size+'" fill="'+(fill||pl.ink)+'"'+(pl.inkStroke?' stroke="'+pl.inkStroke+'" stroke-width="2.5" paint-order="stroke" stroke-linejoin="round"':'')+'>'+str+'</text>'}
var BUMP='M8 72 Q6 32 34 22 L136 14 Q154 14 154 32 L154 60 Q154 76 138 78 L26 82 Q9 83 8 72 Z';
var TRIG='M22 96 Q4 52 28 18 Q38 4 70 4 L142 4 Q156 4 156 18 L156 80 Q156 94 142 94 L40 98 Q26 99 22 96 Z';
var CROSS='M80 22 L120 22 L120 80 L178 80 L178 120 L120 120 L120 178 L80 178 L80 120 L22 120 L22 80 L80 80 Z';
function plate(kind){var g=u(),b=u(),pl=T.plate(g,kind||'body');pl.blur=b;pl.defs=(pl.defs||'')+'<filter id="'+b+'" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="3.2"/></filter>'+sheen(g+'s',pl.sheen);pl.sh=g+'s';return pl}
function gloss(pl,d,tr){return pl.sheen?'<path d="'+d+'" fill="url(#'+pl.sh+')" '+(tr||'')+'/>':''}
var out={COL:T.col,all:['A','B','X','Y','LB','RB','LT','RT','LS','RS','DPAD','BACK','GUIDE','START','L3','R3']};
out.knob=function(id,w,h){var pl=plate('inner'),r='';for(var k=14;k<=34;k+=6)r+='<circle cx="50" cy="50" r="'+k+'" fill="none" stroke="'+pl.ink+'" stroke-opacity=".18" stroke-width="1.6"/>';
 return sv('0 0 100 100',w,h,'<defs>'+pl.defs+'</defs>'+shape('c',[50,50,44],pl)+r+txt(50,59,22,id==='LS'?'L':'R',pl)+(pl.sheen?'<ellipse cx="50" cy="28" rx="27" ry="13" fill="url(#'+pl.sh+')"/>':''))};
out.svg=function(id,w,h){var pl=plate('body'),c;
 if(T.col[id]){return sv('0 0 100 100',w,h,T.face(id,T.col[id],u))}
 if(id==='LB'||id==='RB'){var m=id==='RB';return sv('0 0 160 84',w,h,'<defs>'+pl.defs+'</defs><g transform="'+(m?'translate(160 0) scale(-1 1)':'')+'">'+shape('p',BUMP,pl,80,50)+gloss(pl,'M16 62 Q16 34 38 28 L134 20 Q146 20 148 28 L146 34 L40 42 Q24 46 22 64 Z')+'</g>'+txt(80,58,30,id,pl))}
 if(id==='LT'||id==='RT'){var m2=id==='RT',rg='';for(var i=0;i<4;i++)rg+='<path d="M'+(30+i*3)+' '+(26+i*14)+' L148 '+(22+i*14)+'" stroke="'+pl.ink+'" stroke-opacity=".28" stroke-width="2.4"/>';
  return sv('0 0 160 104',w,h,'<defs>'+pl.defs+'</defs><g transform="'+(m2?'translate(160 0) scale(-1 1)':'')+'">'+shape('p',TRIG,pl,90,50)+rg+gloss(pl,'M30 20 Q40 10 70 10 L142 10 Q150 10 150 18 L150 30 L44 34 Q30 34 30 20Z')+'</g>'+txt(92,72,30,id,pl))}
 if(id==='LS'||id==='RS'){var t='';for(var k=0;k<16;k++)t+='<rect x="98" y="8" width="4" height="12" rx="2" fill="'+pl.ink+'" opacity=".45" transform="rotate('+(k*22.5)+' 100 100)"/>';
  return sv('0 0 200 200',w,h,'<defs>'+pl.defs+'</defs>'+shape('c',[100,100,94],pl)+'<circle cx="100" cy="100" r="80" fill="rgba(0,0,0,.5)"/>'+t+'<circle cx="100" cy="100" r="66" fill="none" stroke="'+pl.ink+'" stroke-opacity=".2" stroke-width="2"/>')}
 if(id==='DPAD'){var pi=plate('inner');return sv('0 0 200 200',w,h,'<defs>'+pl.defs+pi.defs+'</defs>'+shape('c',[100,100,94],pl)+shape('p',CROSS,pi,100,100)+gloss(pi,'M80 24 L120 24 L120 60 L80 60Z')+'<g fill="'+pi.ink+'" opacity=".85"><path d="M100 36 L112 58 L88 58Z"/><path d="M100 164 L112 142 L88 142Z"/><path d="M36 100 L58 88 L58 112Z"/><path d="M164 100 L142 88 L142 112Z"/></g><circle cx="100" cy="100" r="12" fill="rgba(0,0,0,.45)" stroke="'+pi.ink+'" stroke-opacity=".3" stroke-width="2"/>')}
 var G={BACK:'<path d="M28 50 L48 32 L48 43 L72 43 L72 57 L48 57 L48 68 Z" fill="'+pl.ink+'"/>',START:'<path d="M38 34 L68 50 L38 66 Z" fill="'+pl.ink+'"/>',
  GUIDE:'<circle cx="50" cy="50" r="28" fill="none" stroke="'+(T.guide||pl.ink)+'" stroke-width="5" stroke-dasharray="38 8" transform="rotate(-70 50 50)"/><path d="M39 39 L61 61 M61 39 L39 61" stroke="'+pl.ink+'" stroke-width="7" stroke-linecap="round"/>',
  L3:txt(50,62,32,'L3',pl),R3:txt(50,62,32,'R3',pl)};
 if(G[id])return sv('0 0 100 100',w,h,'<defs>'+pl.defs+'</defs>'+shape('c',[50,50,45],pl)+G[id]+(pl.sheen?'<ellipse cx="50" cy="29" rx="28" ry="13" fill="url(#'+pl.sh+')"/>':''));
 return ''};
return out}

window.ICONS=makeIcons({col:{A:'#7dffb0',B:'#ff8a8a',X:'#8ccaff',Y:'#ffe58a'},guide:'#7dffb0',
plate:function(g,k){return {fill:k==='inner'?'rgba(255,255,255,.2)':'rgba(255,255,255,.1)',stroke:'rgba(255,255,255,.8)',sw:2,ink:'#ffffff',sheen:.4,fw:500}},
face:function(id,c,u){var g=u();return '<defs><linearGradient id="'+g+'" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff" stop-opacity=".45"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></linearGradient></defs><circle cx="50" cy="50" r="46" fill="rgba(255,255,255,.1)" stroke="rgba(255,255,255,.85)" stroke-width="2"/><circle cx="50" cy="50" r="40" fill="none" stroke="'+c+'" stroke-width="1.5" opacity=".8"/><text x="50" y="65" text-anchor="middle" font-family="Roboto,Arial" font-weight="500" font-size="44" fill="'+c+'">'+id+'</text><ellipse cx="50" cy="28" rx="30" ry="14" fill="url(#'+g+')"/>'}});
