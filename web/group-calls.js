/* NEXCHAT web group mesh calling */
let webGroupCall=null, groupInvitePrompt=null, groupInvitePollBusy=false;
function groupCallSignal(call,type,to,payload={}) {
  return client.from('call_signals').insert({call_id:call.id,chat_id:call.chatId,from_user_id:user.id,to_user_id:to,signal_type:type,payload});
}
function groupCallStatus(s){const el=$('call-status');if(el)el.textContent=s}
function groupCallRenderRemote(peerId,stream,video){
  let wrap=document.getElementById('group-remote-'+peerId);
  if(!wrap){wrap=document.createElement('div');wrap.id='group-remote-'+peerId;wrap.style.cssText='display:flex;flex-direction:column;gap:4px;padding:8px;border:1px solid #dce5f0;border-radius:12px;min-width:120px';const grid=$('group-call-remotes');if(grid)grid.appendChild(wrap)}
  wrap.innerHTML='';
  const name=profilesById.get(peerId)?.display_name||profilesById.get(peerId)?.username||'Участник';
  const label=document.createElement('small');label.textContent=name;wrap.appendChild(label);
  if(video){const v=document.createElement('video');v.autoplay=true;v.playsInline=true;v.srcObject=stream;v.style.cssText='width:100%;max-height:180px;border-radius:9px;background:#111';wrap.appendChild(v)}
  const a=document.createElement('audio');a.autoplay=true;a.playsInline=true;a.srcObject=stream;wrap.appendChild(a);a.play().catch(()=>groupCallStatus('Нажмите на страницу, чтобы разрешить звук.'));
}
function groupCallEnsurePeer(peerId,initiator){
  const c=webGroupCall;if(!c||peerId===user.id)return null;
  if(c.peers.has(peerId))return c.peers.get(peerId);
  const pc=new RTCPeerConnection(c.rtcConfig),entry={pc,pendingIce:[],remoteSet:false};
  c.peers.set(peerId,entry);
  c.stream.getTracks().forEach(t=>pc.addTrack(t,c.stream));
  pc.onicecandidate=e=>{if(e.candidate&&webGroupCall===c)groupCallSignal(c,'ice',peerId,{candidate:e.candidate.toJSON()}).then(({error})=>{if(error)console.warn(error)})};
  pc.ontrack=e=>{const stream=e.streams?.[0];if(stream)groupCallRenderRemote(peerId,stream,c.video)};
  pc.oniceconnectionstatechange=()=>{if(pc.iceConnectionState==='failed')groupCallStatus('Связь с одним из участников не установлена. Проверьте TURN-сервер.')};
  if(initiator)entry.offerPromise=(async()=>{const offer=await pc.createOffer();await pc.setLocalDescription(offer);const {error}=await groupCallSignal(c,'offer',peerId,{sdp:offer.sdp,group:true,video:c.video});if(error)throw error})().catch(e=>{console.warn(e);groupCallStatus('Ошибка соединения с участником: '+e.message)});
  return entry;
}
async function groupCallPollSignals(){
  const c=webGroupCall;if(!c)return;
  const {data,error}=await client.from('call_signals').select('id,from_user_id,signal_type,payload').eq('call_id',c.id).eq('to_user_id',user.id).order('created_at',{ascending:true}).limit(300);
  if(error)throw error;
  for(const s of data||[]){
    if(c.seen.has(s.id))continue;c.seen.add(s.id);
    const peer=s.from_user_id;if(!peer||peer===user.id)continue;
    if(s.signal_type==='offer'&&s.payload?.group){
      const entry=groupCallEnsurePeer(peer,false);if(!entry)continue;
      if(entry.pc.signalingState!=='stable')continue;
      await entry.pc.setRemoteDescription({type:'offer',sdp:s.payload.sdp});entry.remoteSet=true;
      for(const ice of entry.pendingIce)await entry.pc.addIceCandidate(ice);entry.pendingIce=[];
      const answer=await entry.pc.createAnswer();await entry.pc.setLocalDescription(answer);
      const sent=await groupCallSignal(c,'answer',peer,{sdp:answer.sdp,group:true});if(sent.error)throw sent.error;
    }else if(s.signal_type==='answer'&&s.payload?.group){
      const entry=c.peers.get(peer);if(!entry||entry.pc.remoteDescription)continue;
      await entry.pc.setRemoteDescription({type:'answer',sdp:s.payload.sdp});entry.remoteSet=true;
      for(const ice of entry.pendingIce)await entry.pc.addIceCandidate(ice);entry.pendingIce=[];
    }else if(s.signal_type==='ice'&&s.payload?.candidate){
      const entry=groupCallEnsurePeer(peer,false);const candidate=new RTCIceCandidate(s.payload.candidate);
      if(entry.pc.remoteDescription)await entry.pc.addIceCandidate(candidate);else entry.pendingIce.push(candidate);
    }else if(['hangup','left','reject','decline'].includes(s.signal_type)){
      const entry=c.peers.get(peer);if(entry){entry.pc.close();c.peers.delete(peer)}
      document.getElementById('group-remote-'+peer)?.remove();
    }
  }
}
async function groupCallSyncParticipants(){
  const c=webGroupCall;if(!c)return;
  const {data,error}=await client.from('group_call_participants').select('user_id,status').eq('call_id',c.id);
  if(error)throw error;
  const joined=(data||[]).filter(p=>p.status==='joined'&&p.user_id!==user.id).map(p=>p.user_id);
  for(const peer of joined){
    if(!c.peers.has(peer)&&user.id.localeCompare(peer)<0)groupCallEnsurePeer(peer,true);
  }
  groupCallStatus('Групповой звонок · участников: '+((data||[]).filter(p=>p.status==='joined').length));
}
async function startWebGroupCall(video=false){
  if(!activeChat?.is_group){alert('Откройте групповой чат.');return}
  if(webCall||webGroupCall){alert('Сначала завершите текущий звонок.');return}
  if(!navigator.mediaDevices?.getUserMedia||!window.RTCPeerConnection){alert('Браузер не поддерживает WebRTC или доступ к микрофону.');return}
  try{
    const {data:members,error:membersError}=await client.from('chat_members').select('user_id').eq('chat_id',activeChat.id);
    if(membersError)throw membersError;
    const ids=[...new Set((members||[]).map(x=>x.user_id))];
    if(ids.length<2)throw Error('В группе пока нет других участников.');
    if(ids.length>5)throw Error('Веб-групповой звонок поддерживает до пяти участников вместе с вами.');
    const rtcConfig=await getWebRtcConfig(),stream=await navigator.mediaDevices.getUserMedia({audio:true,video:video?{facingMode:'user'}:false});
    const id=crypto.randomUUID();
    const {error:sessionError}=await client.from('group_call_sessions').insert({call_id:id,chat_id:activeChat.id,caller_id:user.id,media_type:video?'video':'audio',status:'ringing'});
    if(sessionError)throw sessionError;
    const rows=ids.map(uid=>({call_id:id,user_id:uid,status:uid===user.id?'joined':'invited',...(uid===user.id?{joined_at:new Date().toISOString()}:{})}));
    const {error:partError}=await client.from('group_call_participants').insert(rows);if(partError)throw partError;
    webGroupCall={id,chatId:activeChat.id,rtcConfig,stream,video,peers:new Map(),seen:new Set(),poll:null,sync:null};
    $('call-modal').classList.remove('hidden');$('call-title').textContent=video?'Групповой видеозвонок':'Групповой звонок';$('call-status').textContent='Приглашаем участников…';
    $('call-camera').style.display=video?'inline-block':'none';$('call-local-video').style.display=video?'block':'none';$('call-local-video').srcObject=video?stream:null;
    const grid=document.createElement('div');grid.id='group-call-remotes';grid.style.cssText='display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:8px;max-height:38vh;overflow:auto';
    $('call-status').after(grid);
    for(const peer of ids.filter(x=>x!==user.id)){const {error}=await groupCallSignal(webGroupCall,'group_invite',peer,{group:true,video,caller_id:user.id});if(error)throw error}
    const {error:sessionUpdateError}=await client.from('group_call_sessions').update({status:'ongoing'}).eq('call_id',id);if(sessionUpdateError)console.warn(sessionUpdateError);
    webGroupCall.poll=setInterval(()=>groupCallPollSignals().catch(e=>groupCallStatus('Ошибка сигнализации: '+e.message)),800);
    webGroupCall.sync=setInterval(()=>groupCallSyncParticipants().catch(console.warn),1800);
    await groupCallSyncParticipants();
  }catch(e){if(webGroupCall)await endWebGroupCall(false);alert('Не удалось начать групповой звонок: '+e.message)}
}
async function acceptWebGroupInvite(){
  const inv=groupInvitePrompt;if(!inv)return;
  try{
    const {data:sessionRow,error}=await client.from('group_call_sessions').select('call_id,chat_id,status,media_type').eq('call_id',inv.call_id).maybeSingle();
    if(error)throw error;if(!sessionRow||!['ringing','ongoing'].includes(sessionRow.status))throw Error('Этот звонок уже завершён.');
    const {data:part,error:partError}=await client.from('group_call_participants').select('status').eq('call_id',inv.call_id).eq('user_id',user.id).maybeSingle();
    if(partError)throw partError;if(!part||!['invited','ringing'].includes(part.status))throw Error('Приглашение больше не активно.');
    const rtcConfig=await getWebRtcConfig(),video=!!inv.payload?.video;
    const stream=await navigator.mediaDevices.getUserMedia({audio:true,video:video?{facingMode:'user'}:false});
    const {error:updateError}=await client.from('group_call_participants').update({status:'joined',joined_at:new Date().toISOString()}).eq('call_id',inv.call_id).eq('user_id',user.id);
    if(updateError)throw updateError;
    webGroupCall={id:inv.call_id,chatId:inv.chat_id,rtcConfig,stream,video,peers:new Map(),seen:new Set([inv.id]),poll:null,sync:null};
    $('call-modal').classList.remove('hidden');$('call-title').textContent=video?'Групповой видеозвонок':'Групповой звонок';$('call-status').textContent='Подключаемся к участникам…';
    $('call-camera').style.display=video?'inline-block':'none';$('call-local-video').style.display=video?'block':'none';$('call-local-video').srcObject=video?stream:null;
    const grid=document.createElement('div');grid.id='group-call-remotes';grid.style.cssText='display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:8px;max-height:38vh;overflow:auto';$('call-status').after(grid);
    webGroupCall.poll=setInterval(()=>groupCallPollSignals().catch(e=>groupCallStatus('Ошибка сигнализации: '+e.message)),800);
    webGroupCall.sync=setInterval(()=>groupCallSyncParticipants().catch(console.warn),1800);
    groupInvitePrompt=null;$('modal').classList.add('hidden');await groupCallSyncParticipants();
  }catch(e){alert('Не удалось принять групповой звонок: '+e.message);await endWebGroupCall(false)}
}
async function checkIncomingGroupInvites(){
  if(!session||webGroupCall||webCall||groupInvitePrompt||groupInvitePollBusy)return;
  groupInvitePollBusy=true;
  try{
    const {data,error}=await client.from('call_signals').select('id,call_id,chat_id,from_user_id,payload,created_at').eq('to_user_id',user.id).eq('signal_type','group_invite').order('created_at',{ascending:false}).limit(8);
    if(error)throw error;
    const inv=(data||[]).find(x=>Date.now()-new Date(x.created_at).getTime()<60000);
    if(!inv)return;
    const {data:part,error:partError}=await client.from('group_call_participants').select('status').eq('call_id',inv.call_id).eq('user_id',user.id).maybeSingle();
    if(partError||!part||!['invited','ringing'].includes(part.status))return;
    groupInvitePrompt=inv;
    const peer=profilesById.get(inv.from_user_id),name=peer?.display_name||peer?.username||'Участник группы';
    showModal('Приглашение в групповой звонок','<p>'+escapeHtml(name)+' приглашает вас в групповой '+(inv.payload?.video?'видеозвонок':'звонок')+'.</p>',async()=>{ $('modal').classList.add('hidden');await acceptWebGroupInvite()});
    $('modal-cancel').onclick=async()=>{await client.from('group_call_participants').update({status:'declined',left_at:new Date().toISOString()}).eq('call_id',inv.call_id).eq('user_id',user.id);await client.from('call_signals').insert({call_id:inv.call_id,chat_id:inv.chat_id,from_user_id:user.id,to_user_id:inv.from_user_id,signal_type:'decline',payload:{group:true}});groupInvitePrompt=null;$('modal').classList.add('hidden')};
  }catch(e){console.warn('Group invite polling failed',e)}finally{groupInvitePollBusy=false}
}
async function endWebGroupCall(send=true){
  const c=webGroupCall;if(!c){$('call-modal').classList.add('hidden');return}
  webGroupCall=null;if(c.poll)clearInterval(c.poll);if(c.sync)clearInterval(c.sync);
  if(send){for(const peer of c.peers.keys())await groupCallSignal(c,'hangup',peer,{group:true}).catch(()=>{});}
  for(const x of c.peers.values())x.pc.close();c.stream.getTracks().forEach(t=>t.stop());
  await client.from('group_call_participants').update({status:'left',left_at:new Date().toISOString()}).eq('call_id',c.id).eq('user_id',user.id);
  const {data:remaining}=await client.from('group_call_participants').select('user_id,status').eq('call_id',c.id).eq('status','joined');
  if(!remaining?.length)await client.from('group_call_sessions').update({status:'completed',ended_at:new Date().toISOString()}).eq('call_id',c.id);
  $('call-local-video').srcObject=null;$('call-local-video').style.display='none';$('call-camera').style.display='none';
  $('group-call-remotes')?.remove();$('call-modal').classList.add('hidden');
}
function installWebGroupCallUi(){
  const head=document.querySelector('.chat-head');if(!head||$('group-call-button'))return;
  const b=document.createElement('button');b.id='group-call-button';b.className='icon-btn';b.title='Групповой звонок';b.textContent='👥';b.style.display='none';b.onclick=()=>startWebGroupCall(false);
  const v=document.createElement('button');v.id='group-video-call-button';v.className='icon-btn';v.title='Групповой видеозвонок';v.textContent='▣+';v.style.display='none';v.onclick=()=>startWebGroupCall(true);
  $('video-call').after(b);b.after(v);
}
installWebGroupCallUi();
const _nexchatSelectChat=selectChat;
selectChat=async function(id){await _nexchatSelectChat(id);const isGroup=!!activeChat?.is_group;$('group-call-button').style.display=isGroup?'grid':'none';$('group-video-call-button').style.display=isGroup?'grid':'none';$('voice-call').style.display=isGroup?'none':'grid';$('video-call').style.display=isGroup?'none':'grid'};
const _nexchatCheckIncomingCalls=checkIncomingCalls;
checkIncomingCalls=async function(){await checkIncomingGroupInvites();if(!webGroupCall)await _nexchatCheckIncomingCalls()};
const _nexchatEndWebCall=endWebCall;
endWebCall=async function(send=true){if(webGroupCall){await endWebGroupCall(send);return}return _nexchatEndWebCall(send)};
const _nexchatLogout=$('logout').onclick;
$('call-end').onclick=()=>webGroupCall?endWebGroupCall(true):endWebCall(true);
