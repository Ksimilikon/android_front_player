use api::mods::*;
use jni::{
    EnvUnowned,
    errors::ThrowRuntimeExAndDefault,
    jni_str,
    objects::{JClass, JString},
    strings::JNIString,
};
use serde_json::{Value, json};
use std::{
    ffi::{CStr, CString, c_char},
    ptr,
};

fn string(p: *const c_char) -> String {
    if p.is_null() {
        String::new()
    } else {
        unsafe { CStr::from_ptr(p) }.to_string_lossy().into_owned()
    }
}

fn flatten<'a>(elements: &'a [Element], out: &mut Vec<&'a Element>) {
    for element in elements {
        if matches!(element, Element::Box { .. }) {
            flatten(element.children(), out)
        } else {
            out.push(element)
        }
    }
}

fn tab_elements(id: &CStr, tab: u32) -> Result<(String, Vec<&Element>), ModStatus> {
    let mut raw = ptr::null();
    ModStatus::check(unsafe { mods_get_tab(id.as_ptr(), tab, &mut raw) }.code())?;
    let tab = unsafe { raw.as_ref() }.ok_or(ModStatus::InvalidArg)?;
    let mut elements = Vec::new();
    flatten(tab.elements(), &mut elements);
    Ok((string(tab.title), elements))
}

fn snapshot() -> Result<Value, ModStatus> {
    let mut list = FFIModsList {
        ptr: ptr::null_mut(),
        len: 0,
    };
    ModStatus::check(unsafe { mods_get_list(&mut list) }.code())?;
    let result = (|| {
        let mut mods = Vec::new();
        for i in 0..list.len {
            let m = unsafe { &*list.ptr.add(i) };
            let id = unsafe { CStr::from_ptr(m.path) };
            let mut tabs = Vec::new();
            let mut count = 0;
            if m.state == FFIModState::Running {
                ModStatus::check(unsafe { mods_get_tab_count(id.as_ptr(), &mut count) }.code())?;
            }
            for t in 0..count {
                let (title, elements) = tab_elements(id, t)?;
                let rows: Vec<_> = elements
                    .iter()
                    .map(|e| {
                        let title = e.title().map(CStr::to_string_lossy);
                        match **e {
                            Element::Input { hint, buf, cap } => {
                                json!(["input", string(hint), string(buf), cap])
                            }
                            Element::Text { .. } => json!(["text", title]),
                            Element::Button { .. } => json!(["button", title]),
                            Element::Toggle { on, .. } => json!(["toggle", title, on]),
                            Element::Select { selected, .. } => json!([
                                "select",
                                title,
                                e.strings().map(CStr::to_string_lossy).collect::<Vec<_>>(),
                                selected
                            ]),
                            Element::List { on_select, .. } => json!([
                                if on_select.is_some() {
                                    "list"
                                } else {
                                    "labels"
                                },
                                "",
                                e.strings().map(CStr::to_string_lossy).collect::<Vec<_>>()
                            ]),
                            _ => Value::Null,
                        }
                    })
                    .collect();
                tabs.push(json!({"title":title,"rows":rows}));
            }
            mods.push(json!({"id":string(m.path),"name":string(m.name),"description":string(m.description),"version":string(m.version),"state":m.state as u32,"error":string(m.error_msg),"tabs":tabs}));
        }
        Ok(json!(mods))
    })();
    unsafe { mods_free_list(list) };
    result
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dreamplayer_data_ModNative_snapshot<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) -> JString<'local> {
    env.with_env(|env| match snapshot() {
        Ok(v) => JString::from_str(env, v.to_string()),
        Err(e) => {
            env.throw_new(
                jni_str!("java/lang/IllegalStateException"),
                JNIString::from(e.to_string()),
            )?;
            Ok(JString::null())
        }
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dreamplayer_data_ModNative_register(
    _: EnvUnowned,
    _: JClass,
) -> i32 {
    unsafe { mods_add_static(c"ytdlp".as_ptr(), &rs_mod_ytdlp::MOD) }.code() as i32
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dreamplayer_data_ModNative_command<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    id: JString<'local>,
    tab: i32,
    row: i32,
    target: i32,
    value: JString<'local>,
) -> i32 {
    env.with_env(|env| -> jni::errors::Result<i32> {
        let result = (|| {
            let name = id.try_to_string(env).map_err(|_| ModStatus::InvalidArg)?;
            let id = CString::new(name).map_err(|_| ModStatus::InvalidArg)?;
            if tab < 0 {
                return ModStatus::check(
                    unsafe {
                        if target == 1 {
                            mods_start(id.as_ptr())
                        } else {
                            mods_stop(id.as_ptr())
                        }
                    }
                    .code(),
                );
            }
            let (_, elements) = tab_elements(&id, tab as u32)?;
            let e = *elements.get(row as usize).ok_or(ModStatus::InvalidArg)?;
            if let Element::Input { buf, cap, .. } = *e {
                let text = value
                    .try_to_string(env)
                    .map_err(|_| ModStatus::InvalidArg)?;
                let bytes = CString::new(text).map_err(|_| ModStatus::InvalidArg)?;
                let bytes = bytes.as_bytes_with_nul();
                if bytes.len() > cap || buf.is_null() {
                    return Err(ModStatus::InvalidArg);
                }
                unsafe { ptr::copy_nonoverlapping(bytes.as_ptr(), buf.cast(), bytes.len()) };
                Ok(())
            } else {
                ModStatus::check(unsafe { mods_activate(id.as_ptr(), e, target as u64) }.code())
            }
        })();
        Ok(result.err().unwrap_or(ModStatus::Ok).code() as i32)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}
