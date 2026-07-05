package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.viewmodel.AppViewModel
import com.example.viewmodel.TargetContact
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("WhatsApp Automate", appName)
  }

  @Test
  fun `test generateWhatsAppIntents correctly personalizes and formats intents`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val fakeDao = object : AppDao {
        override fun getAllTemplates(): Flow<List<TemplateEntity>> = flowOf(emptyList())
        override suspend fun insertTemplate(template: TemplateEntity) {}
        override suspend fun deleteTemplateById(id: Int) {}
        override fun getAllContactGroups(): Flow<List<ContactGroupEntity>> = flowOf(emptyList())
        override suspend fun insertContactGroup(group: ContactGroupEntity): Long = 0L
        override suspend fun deleteContactGroupById(id: Int) {}
        override fun getContactsForGroup(groupId: Int): Flow<List<ContactEntity>> = flowOf(emptyList())
        override suspend fun getContactsForGroupSync(groupId: Int): List<ContactEntity> = emptyList()
        override suspend fun insertContact(contact: ContactEntity) {}
        override suspend fun deleteContactById(id: Int) {}
        override fun getAllHistoryLogs(): Flow<List<HistoryLogEntity>> = flowOf(emptyList())
        override suspend fun insertHistoryLog(log: HistoryLogEntity) {}
        override suspend fun clearHistoryLogs() {}
    }
    val repository = AppRepository(fakeDao)
    val viewModel = AppViewModel(ApplicationProvider.getApplicationContext(), repository)

    val contacts = listOf(
        TargetContact(name = "Alice", phone = "+15551234", var1 = "PromoCode1"),
        TargetContact(name = "Bob", phone = "+15555678", var1 = "PromoCode2")
    )
    val template = "Hello {name}, your code is {var1}."

    val intents = viewModel.generateWhatsAppIntents(contacts, template)

    assertEquals(2, intents.size)
    
    val intent1 = intents[0]
    assertNotNull(intent1.data)
    assertEquals(Intent.ACTION_VIEW, intent1.action)
    val uriString1 = intent1.data.toString()
    assert(uriString1.contains("phone=+15551234"))
    assert(uriString1.contains("text=Hello+Alice%2C+your+code+is+PromoCode1."))

    val intent2 = intents[1]
    assertNotNull(intent2.data)
    val uriString2 = intent2.data.toString()
    assert(uriString2.contains("phone=+15555678"))
    assert(uriString2.contains("text=Hello+Bob%2C+your+code+is+PromoCode2."))
  }
}
