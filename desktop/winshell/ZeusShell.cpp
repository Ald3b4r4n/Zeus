// "Enviar com Zeus" no menu do botão direito do Explorador (IExplorerCommand).
//
// O menu do Windows 11 só aceita itens de programas com identidade de pacote; AppxManifest.xml dá
// essa identidade a esta DLL. No Windows 10 e em "Mostrar mais opções", a mesma DLL é registrada
// direto no registro. Quem registra é o app (ExplorerMenu.kt). Compilar: build.ps1.

#include <windows.h>
#include <shlwapi.h>
#include <shobjidl_core.h>
#include <wrl/client.h>
#include <wrl/implements.h>
#include <wrl/module.h>
#include <new>
#include <string>

using namespace Microsoft::WRL;

namespace {

/** O Zeus.exe instalado, que o app grava ao abrir. Vazio = o Zeus foi desinstalado. */
std::wstring ZeusExe() {
    wchar_t path[1024];
    DWORD bytes = sizeof(path);
    if (RegGetValueW(HKEY_CURRENT_USER, L"Software\\Zeus", L"App", RRF_RT_REG_SZ, nullptr, path, &bytes) != ERROR_SUCCESS) return {};
    return PathFileExistsW(path) ? path : L"";
}

/** Um caminho por linha: uma seleção grande não cabe na linha de comando. */
HRESULT ReadSelection(IShellItemArray* items, std::wstring& list) {
    DWORD count = 0;
    HRESULT hr = items->GetCount(&count);
    for (DWORD i = 0; SUCCEEDED(hr) && i < count; ++i) {
        ComPtr<IShellItem> item;
        PWSTR path = nullptr;
        hr = items->GetItemAt(i, &item);
        if (SUCCEEDED(hr)) hr = item->GetDisplayName(SIGDN_FILESYSPATH, &path);
        if (SUCCEEDED(hr)) {
            list.append(path).append(L"\n");
            CoTaskMemFree(path);
        }
    }
    return hr;
}

HRESULT LastError() { return HRESULT_FROM_WIN32(GetLastError()); }

/** Grava a lista em %TEMP%; o Zeus a lê e apaga. */
HRESULT WriteList(const std::wstring& list, wchar_t (&file)[MAX_PATH]) {
    wchar_t dir[MAX_PATH];
    DWORD length = GetTempPathW(MAX_PATH, dir);
    if (length == 0 || length >= MAX_PATH || !GetTempFileNameW(dir, L"zeu", 0, file)) return LastError();
    HANDLE out = CreateFileW(file, GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_TEMPORARY, nullptr);
    if (out == INVALID_HANDLE_VALUE) return LastError();
    DWORD bytes = static_cast<DWORD>(list.size() * sizeof(wchar_t)), written = 0;
    HRESULT hr = WriteFile(out, list.data(), bytes, &written, nullptr) && written == bytes ? S_OK : E_FAIL;
    CloseHandle(out);
    if (FAILED(hr)) DeleteFileW(file);
    return hr;
}

/** Só o nome do arquivo vai na linha de comando: a pasta pode ter letras que o Java não recebe bem. */
HRESULT OpenZeus(const std::wstring& exe, const wchar_t* file) {
    std::wstring command = L"\"" + exe + L"\" --send-list " + PathFindFileNameW(file);
    STARTUPINFOW startup = {sizeof(startup)};
    PROCESS_INFORMATION process = {};
    if (!CreateProcessW(exe.c_str(), command.data(), nullptr, nullptr, FALSE, 0, nullptr, nullptr, &startup, &process)) return LastError();
    // Quem mostra a janela pode ser um Zeus que já estava aberto, e não este processo.
    AllowSetForegroundWindow(ASFW_ANY);
    CloseHandle(process.hThread);
    CloseHandle(process.hProcess);
    return S_OK;
}

}  // namespace

// O mesmo CLSID está em AppxManifest.xml e em ExplorerMenu.kt.
class __declspec(uuid("3B9D2FCC-4EEB-4B1A-B3C9-FB74AEBB0C19")) SendCommand final
    : public RuntimeClass<RuntimeClassFlags<ClassicCom>, IExplorerCommand> {
public:
    IFACEMETHODIMP GetTitle(IShellItemArray*, LPWSTR* title) override { return SHStrDupW(L"Enviar com Zeus", title); }

    IFACEMETHODIMP GetIcon(IShellItemArray*, LPWSTR* icon) override {
        *icon = nullptr;
        try {
            return SHStrDupW((ZeusExe() + L",0").c_str(), icon);
        } catch (const std::bad_alloc&) {
            return E_OUTOFMEMORY;
        }
    }

    IFACEMETHODIMP GetToolTip(IShellItemArray*, LPWSTR* tip) override {
        *tip = nullptr;
        return E_NOTIMPL;
    }

    IFACEMETHODIMP GetCanonicalName(GUID* name) override {
        *name = __uuidof(SendCommand);
        return S_OK;
    }

    /** Some sem o Zeus instalado e no que não é arquivo do disco (dentro de um .zip, bibliotecas, celular). */
    IFACEMETHODIMP GetState(IShellItemArray* items, BOOL, EXPCMDSTATE* state) override {
        *state = ECS_HIDDEN;
        SFGAOF attributes = 0;
        try {
            if (items && items->GetAttributes(SIATTRIBFLAGS_AND, SFGAO_FILESYSTEM, &attributes) == S_OK && !ZeusExe().empty()) *state = ECS_ENABLED;
        } catch (const std::bad_alloc&) {
        }
        return S_OK;
    }

    IFACEMETHODIMP Invoke(IShellItemArray* items, IBindCtx*) override {
        if (!items) return E_INVALIDARG;
        try {
            std::wstring exe = ZeusExe(), list;
            if (exe.empty()) return HRESULT_FROM_WIN32(ERROR_FILE_NOT_FOUND);
            wchar_t file[MAX_PATH];
            HRESULT hr = ReadSelection(items, list);
            if (SUCCEEDED(hr)) hr = WriteList(list, file);
            if (FAILED(hr)) return hr;
            hr = OpenZeus(exe, file);
            if (FAILED(hr)) DeleteFileW(file);
            return hr;
        } catch (const std::bad_alloc&) {
            return E_OUTOFMEMORY;
        }
    }

    IFACEMETHODIMP GetFlags(EXPCMDFLAGS* flags) override {
        *flags = ECF_DEFAULT;
        return S_OK;
    }

    IFACEMETHODIMP EnumSubCommands(IEnumExplorerCommand** commands) override {
        *commands = nullptr;
        return E_NOTIMPL;
    }
};

CoCreatableClass(SendCommand)

STDAPI DllGetClassObject(REFCLSID clsid, REFIID iid, void** object) {
    return Module<InProc>::GetModule().GetClassObject(clsid, iid, object);
}

STDAPI DllCanUnloadNow() { return Module<InProc>::GetModule().GetObjectCount() == 0 ? S_OK : S_FALSE; }

BOOL WINAPI DllMain(HINSTANCE instance, DWORD reason, LPVOID) {
    if (reason == DLL_PROCESS_ATTACH) DisableThreadLibraryCalls(instance);
    return TRUE;
}
