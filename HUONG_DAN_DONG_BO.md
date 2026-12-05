# Hướng dẫn build Lemuroid có đồng bộ đám mây

Bản fork này có 2 bản build:

| Bản | Lệnh build | Đồng bộ | Cần Google Play Services? |
|---|---|---|---|
| **play** | `assemblePlayDynamicDebug` | Google Drive **và** OneDrive | Có (cho Google Drive) |
| **free** | `assembleFreeDynamicDebug` | OneDrive | Không |

Ở bản play, mục **Cấu hình Google Drive / OneDrive** mở ra một danh sách để chọn liên kết hoặc huỷ liên kết từng dịch vụ. Nếu liên kết cả hai, mỗi lần đồng bộ app sẽ chạy lần lượt Google Drive rồi OneDrive. Phần OneDrive dùng chung module `lemuroid-app-ext-onedrive` cho cả hai bản.

Cả hai bản đều tải core từ GitHub khi cài thẳng file APK (sideload), nên chạy được trên Android TV.

Phần đồng bộ nằm ở **Cài đặt → Khác → Đồng bộ save** (trên TV) hoặc **Cài đặt → Đồng bộ save** (trên điện thoại). Sau khi liên kết tài khoản, màn hình chính trên TV có thêm nút "Đồng bộ".

---

## 0. Chuẩn bị

1. Cài **Android Studio** bản mới (đã kèm JDK 17). Mở SDK Manager và cài **Android SDK 35**. Cần khoảng 10 GB ổ đĩa trống.
2. Mở thư mục dự án này trong Android Studio và chờ Gradle sync xong.
3. Mở `gradle.properties`, đổi package name thành của bạn:
   ```properties
   lemuroid.applicationId=com.tenban.lemuroid
   ```
   Bản debug sẽ tự thêm đuôi `.debug`, ví dụ `com.tenban.lemuroid.debug`. **Package name dùng ở bước đăng ký Google bên dưới phải là tên có đuôi này.**

---

## 1. Bản play: Google Drive

### 1.1. Lấy SHA-1 của khóa ký APK
Chạy trong thư mục dự án:
```powershell
.\gradlew :lemuroid-app:signingReport
```
Tìm dòng `Variant: playDynamicDebug` và chép giá trị `SHA1`. Bản debug được ký bằng `debug.keystore` có sẵn trong repo.

### 1.2. Tạo OAuth client trên Google Cloud
1. Vào https://console.cloud.google.com, tạo một project mới.
2. **APIs & Services → Library**: bật **Google Drive API**.
3. **APIs & Services → OAuth consent screen**:
   - User type: **External**.
   - Điền tên app và email.
   - Scopes: thêm `.../auth/drive.appdata`.
   - Test users: thêm Gmail bạn sẽ dùng trên TV. Khi app còn ở chế độ Testing, chỉ các test user mới đăng nhập được.
4. **APIs & Services → Credentials → Create credentials → OAuth client ID**:
   - Application type: **Android**.
   - Package name: ví dụ `com.tenban.lemuroid.debug`.
   - SHA-1: giá trị ở bước 1.1.

Không cần dán Client ID vào code. Google nhận diện app qua cặp package name + SHA-1.

### 1.3. Build và cài
```powershell
.\gradlew assemblePlayDynamicDebug
```
File APK nằm ở `lemuroid-app/build/outputs/apk/playDynamic/debug/`.

Nếu đăng nhập báo **lỗi 10 (DEVELOPER_ERROR)**, nghĩa là package name hoặc SHA-1 khai báo ở bước 1.2 không khớp với APK.

---

## 2. Bản free: OneDrive

### 2.1. Đăng ký app trên Azure
1. Vào https://portal.azure.com → **Microsoft Entra ID → App registrations → New registration**:
   - Name: tùy chọn, ví dụ `Lemuroid Sync`. Thư mục trên OneDrive sẽ mang tên này: `Ứng dụng/Lemuroid Sync`.
   - Supported account types: **Accounts in any organizational directory and personal Microsoft accounts**.
   - Redirect URI: để trống.
2. Mục **Authentication → Advanced settings → Allow public client flows**: chọn **Yes**, rồi Save. Bắt buộc phải bật vì app đăng nhập bằng mã thiết bị.
3. Mục **API permissions → Add a permission → Microsoft Graph → Delegated**, thêm:
   - `Files.ReadWrite.AppFolder`
   - `User.Read`
   - `offline_access`
4. Mục **Overview**: chép **Application (client) ID**.

### 2.2. Đưa Client ID vào bản build
Trong `gradle.properties`:
```properties
lemuroid.onedriveClientId=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
```
Nếu để trống, mục đồng bộ sẽ bị ẩn, giống bản Lemuroid gốc.

### 2.3. Build và cài
```powershell
.\gradlew assembleFreeDynamicDebug
```
File APK nằm ở `lemuroid-app/build/outputs/apk/freeDynamic/debug/`.

### 2.4. Đăng nhập trên TV
1. Vào **Cài đặt → Khác → Đồng bộ save → Cấu hình OneDrive**.
2. TV hiện một mã khoảng 9 ký tự.
3. Trên điện thoại, mở **https://microsoft.com/devicelogin**, nhập mã đó rồi đăng nhập tài khoản Microsoft.
4. Vài giây sau TV báo "Đã đăng nhập OneDrive". Bật "Bao gồm save" và chọn những máy cần đồng bộ state.

Để huỷ liên kết, bấm lại vào "Cấu hình OneDrive".

App chỉ có quyền đọc/ghi trong thư mục riêng của nó, không thấy các tệp khác trong OneDrive của bạn.

---

## 3. Cài APK lên Android TV
- **Cách 1, dùng adb:** bật Developer options và USB/Network debugging trên TV, rồi chạy:
  ```powershell
  adb connect <IP-của-TV>
  ```
  ```powershell
  adb install -r <đường-dẫn-file.apk>
  ```
- **Cách 2:** chép file APK vào USB, hoặc dùng app "Send Files to TV", rồi mở bằng trình quản lý tệp trên TV.

---

## 4. Bản release (khi muốn phát hành)
- Repo không có `release.jks`. Hãy tạo keystore riêng, đặt tên `release.jks` ở thư mục gốc, rồi sửa mật khẩu trong `lemuroid-app/build.gradle.kts` (mục `signingConfigs`).
- Keystore mới có SHA-1 khác, nên phải thêm một OAuth client Android nữa trên Google Cloud. Package name lúc này không còn đuôi `.debug`.
- Theo GPL-3.0, bạn phải công khai mã nguồn và nên đổi tên app và icon.
- `lemuroid.playDynamicFeatures=true` chỉ dùng khi phát hành bằng AAB lên Google Play. Khi đó cần tải thêm submodule `lemuroid-cores`.

---

## 5. Cách đồng bộ hoạt động
- Dữ liệu đồng bộ gồm 3 thư mục `saves/`, `states/` và `state-previews/`.
- Với mỗi tệp, bản nào sửa sau cùng sẽ được giữ, giống cách bản Google Drive gốc làm.
- Nên đồng bộ xong trên máy này rồi mới chơi tiếp trên máy khác, để tránh hai máy cùng sửa một file save.

## Các file đã thay đổi so với bản gốc
- `gradle.properties`: thêm `lemuroid.applicationId`, `lemuroid.playDynamicFeatures`, `lemuroid.onedriveClientId`.
- `settings.gradle.kts`, `lemuroid-app/build.gradle.kts`: đọc các thuộc tính trên.
- `lemuroid-app-ext-play/.../core/CoreUpdaterImpl.kt`, `GithubCoreDownloader.kt`: tải core từ GitHub khi app không được cài từ Google Play.
- `lemuroid-app-ext-free/`: phần đồng bộ OneDrive gồm `OneDriveAuth.kt`, `OneDriveClient.kt`, `SaveSyncManagerImpl.kt`, `ActivateOneDriveActivity.kt`, cùng manifest, strings và `build.gradle.kts`.
