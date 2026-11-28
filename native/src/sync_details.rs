use api::sync::{
    self, FFISyncEvent, FFISyncEventKind, FFISyncItems, FFISyncSession, FFISyncStatus,
};
use jni::{
    EnvUnowned, JValue,
    errors::ThrowRuntimeExAndDefault,
    jni_sig, jni_str,
    objects::{JClass, JObject, JString},
};
use std::{ffi::CStr, ptr, slice};

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dreamplayer_core_SyncDetails_poll<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: i64,
) -> JObject<'local> {
    env.with_env(|env| {
        let mut event = FFISyncEvent {
            kind: FFISyncEventKind::None,
            status: 0,
            by_peer: false,
            paired_id: 0,
            songs: 0,
            playlists: 0,
        };
        let mut items = FFISyncItems {
            ptr: ptr::null(),
            len: 0,
        };
        let status = unsafe {
            sync::sync_poll_event_details(handle as *mut FFISyncSession, &mut event, &mut items)
        };
        let value = if status == FFISyncStatus::Ok && event.kind != FFISyncEventKind::None {
            let event = env.new_object(
                jni_str!("dev/dreamplayer/core/SyncEvent"),
                jni_sig!("(IIZJII)V"),
                &[
                    JValue::Int(event.kind as i32),
                    JValue::Int(event.status as i32),
                    JValue::Bool(event.by_peer),
                    JValue::Long(event.paired_id),
                    JValue::Int(event.songs as i32),
                    JValue::Int(event.playlists as i32),
                ],
            )?;
            // The session keeps these records alive until the next poll.
            let items = if items.len == 0 {
                &[]
            } else {
                unsafe { slice::from_raw_parts(items.ptr, items.len) }
            };
            let array = env.new_object_array(
                items.len() as i32,
                jni_str!("dev/dreamplayer/core/SyncItem"),
                JObject::null(),
            )?;
            for (index, item) in items.iter().enumerate() {
                env.with_local_frame(4, |env| -> jni::errors::Result<()> {
                    let name = unsafe { CStr::from_ptr(item.name) }.to_string_lossy();
                    let name = JString::from_str(env, &name)?;
                    let item = env.new_object(
                        jni_str!("dev/dreamplayer/core/SyncItem"),
                        jni_sig!("(IJLjava/lang/String;)V"),
                        &[
                            JValue::Int(item.kind as i32),
                            JValue::Long(item.track_id),
                            JValue::Object(&name),
                        ],
                    )?;
                    array.set_element(env, index, item)
                })?;
            }
            let array: JObject = array.into();
            env.new_object(
                jni_str!("dev/dreamplayer/core/SyncEventDetails"),
                jni_sig!("(Ldev/dreamplayer/core/SyncEvent;[Ldev/dreamplayer/core/SyncItem;)V"),
                &[JValue::Object(&event), JValue::Object(&array)],
            )?
        } else {
            JObject::null()
        };
        env.new_object(
            jni_str!("dev/dreamplayer/core/CoreResult"),
            jni_sig!("(ILjava/lang/Object;)V"),
            &[JValue::Int(status as i32), JValue::Object(&value)],
        )
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}
